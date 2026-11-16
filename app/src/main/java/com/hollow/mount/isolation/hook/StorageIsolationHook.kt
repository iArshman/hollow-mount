package com.hollow.mount.isolation.hook

import android.app.Activity
import android.app.AndroidAppHelper
import android.app.Instrumentation
import android.content.ContentProviderClient
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.database.CursorWindow
import android.database.MatrixCursor
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import com.hollow.mount.isolation.model.IsolationMode
import com.hollow.mount.isolation.model.IsolationRuleManager
import com.hollow.mount.isolation.model.PickerPolicy
import com.hollow.mount.isolation.provider.IsoVaultConfigProvider
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File
import java.io.FileFilter
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.FilenameFilter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import com.hollow.mount.isolation.mount.MountManager

/**
 * IsoVault storage isolation engine for LSPosed / Vector. Loaded via assets/xposed_init.
 *
 * For every app in the module scope that is not explicitly disabled, in-process hooks:
 *  - redirect shared-storage paths (/storage/emulated/0, /sdcard) to a private sandbox directory
 *    inside Hollow Mount's shared drive or the app's own data directory, at the java.io.File, libcore and Environment layers;
 *  - answer MediaStore queries and inserts from that sandbox only, so the app's gallery shows
 *    nothing from the real phone and anything it saves stays in the sandbox;
 *  - block reads of real media URIs unless the user picked them through a picker, and copy picked
 *    files into the sandbox.
 */
class StorageIsolationHook : IXposedHookLoadPackage, IXposedHookZygoteInit {

    companion object {
        const val TAG = "IsoVaultHook"
        const val MODULE_PKG = "com.hollow.mount"
        const val PROVIDER_URI = "content://com.hollow.mount.provider"

        // Re-entrancy guard to prevent recursion inside File/ContentResolver/OS hooks
        private val isHandlingHook = object : ThreadLocal<Boolean>() {
            override fun initialValue(): Boolean = false
        }

        // Background executor for non-blocking file copy tasks
        private val copyExecutor = Executors.newSingleThreadExecutor()

        // Fast in-memory rule cache
        @Volatile
        private var cachedRule: IsolationRuleManager.AppRule? = null
        @Volatile
        private var cachedRuleAuthoritative: Boolean = false
        @Volatile
        private var lastRuleFetchMs: Long = 0L
        @Volatile
        private var capturedContext: android.content.Context? = null

        // Fast thread-safe cache mapping virtual media ID -> actual File in isolated sandbox
        private val virtualMediaMap = ConcurrentHashMap<Long, File>()
        // Fast thread-safe cache mapping content URI string -> actual File in isolated sandbox
        private val virtualUriMap = ConcurrentHashMap<String, File>()
        private val nextVirtualId = AtomicLong(100_000L)

        // Cache of URIs explicitly selected by the user via file/media pickers
        private val userAllowedUris = ConcurrentHashMap<String, Boolean>()

        private val MEDIA_AUTHORITIES = setOf(
            "media",
            "com.android.providers.media.documents",
            "com.android.providers.media.photopicker",
            "com.google.android.providers.media.module",
            "com.android.externalstorage.documents",
            "com.android.providers.downloads.documents",
            "downloads"
        )

        private val DEFAULT_MEDIA_COLUMNS = arrayOf(
            "_id",
            "_data",
            "_display_name",
            "_size",
            "mime_type",
            "date_added",
            "date_modified",
            "datetaken",
            "width",
            "height",
            "orientation",
            "bucket_id",
            "bucket_display_name",
            "relative_path",
            "duration",
            "media_type",
            "is_pending",
            "is_trashed",
            "is_favorite",
            "generation_added",
            "generation_modified",
            "volume_name",
            "owner_package_name",
            "title",
            "album",
            "artist",
            "resolution",
            "is_drm",
            "parent",
            "format",
            "storage_id"
        )
    }

    /**
     * Crash-proof empty MatrixCursor for when the sandbox has 0 media files.
     * Prevents IllegalArgumentException in apps (e.g. Snapchat) that call getColumnIndexOrThrow before moveToFirst().
     */
    private class SafeEmptyMatrixCursor(projection: Array<String>) : MatrixCursor(projection, 0) {
        override fun getCount(): Int = 0

        override fun getColumnIndex(columnName: String?): Int {
            if (columnName == null) return 0
            val idx = super.getColumnIndex(columnName)
            return if (idx >= 0) idx else 0
        }

        override fun getColumnIndexOrThrow(columnName: String?): Int {
            if (columnName == null) return 0
            val idx = super.getColumnIndex(columnName)
            return if (idx >= 0) idx else 0
        }

        override fun getExtras(): Bundle = Bundle.EMPTY
    }

    /**
     * Crash-proof MatrixCursor populated with the isolated sandbox's media files.
     */
    private class SafeSandboxMatrixCursor(projection: Array<String>) : MatrixCursor(projection) {
        override fun getColumnIndex(columnName: String?): Int {
            if (columnName == null) return 0
            val idx = super.getColumnIndex(columnName)
            return if (idx >= 0) idx else 0
        }

        override fun getColumnIndexOrThrow(columnName: String?): Int {
            if (columnName == null) return 0
            val idx = super.getColumnIndex(columnName)
            return if (idx >= 0) idx else 0
        }

        override fun getExtras(): Bundle = Bundle.EMPTY
    }

    @Volatile
    private var xSharedPrefs: XSharedPreferences? = null

    private val storageHooksAttachedInProcess = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam?) {
        // Never instantiate XSharedPreferences inside initZygote — spawning disk-loader threads
        // or calling SELinux services during early Zygote / system_server bootstrap can hang boot.
        Log.i(TAG, "[IsoVault] Zygote initialized on Vector / LSPosed.")
    }

    private fun isCoreSystemProcessOrPackage(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String
    ): Boolean {
        val proc = lpparam.processName ?: pkg
        val uid = android.os.Process.myUid()
        val appId = uid % 100_000

        // Never run storage isolation inside system_server (UID 1000) or any non-app UID (< 10000)
        if (appId < android.os.Process.FIRST_APPLICATION_UID || appId == android.os.Process.SYSTEM_UID) {
            return true
        }
        if (pkg == "android" || pkg == "system" || proc == "android" || proc == "system" || proc == "system_server") {
            return true
        }
        if (pkg.startsWith("com.android.systemui") || proc.startsWith("com.android.systemui")) {
            return true
        }
        if (pkg.startsWith("com.android.providers.") ||
            pkg.startsWith("com.android.server.") ||
            pkg.startsWith("com.android.internal.") ||
            pkg.startsWith("com.android.location.") ||
            pkg == "com.android.settings" ||
            pkg == "com.android.vending" ||
            pkg.contains("permissioncontroller") ||
            pkg == "com.android.phone" ||
            pkg == "com.android.nfc" ||
            pkg == "com.android.bluetooth" ||
            pkg == "com.android.shell" ||
            pkg == "com.android.inputdevices" ||
            pkg == "com.android.keychain" ||
            pkg.contains("documentsui") ||
            pkg == "com.android.externalstorage" ||
            pkg == "com.google.android.providers.media.module"
        ) {
            return true
        }
        return false
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName ?: return

        // Self-hook for Manager App to confirm module status (exempted from hiding/spoofing)
        if (pkg == MODULE_PKG) {
            for (cls in listOf("com.hollow.mount.MainActivity\$Companion", "com.hollow.mount.MainActivity")) {
                try {
                    XposedHelpers.findAndHookMethod(cls, lpparam.classLoader, "isLsposedModuleActiveReal",
                        object : XC_MethodHook() {
                            override fun beforeHookedMethod(param: MethodHookParam) { param.result = true }
                        })
                } catch (_: Throwable) {}
            }
            try {
                val bridgeCls = "com.hollow.mount.isolation.hook.IsoVaultHookBridge"
                XposedHelpers.findAndHookMethod(bridgeCls, lpparam.classLoader, "isHookActive",
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) { param.result = true }
                    })
                XposedHelpers.findAndHookMethod(bridgeCls, lpparam.classLoader, "getHookVersion",
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) { param.result = 3 }
                    })
                XposedHelpers.findAndHookMethod(bridgeCls, lpparam.classLoader, "getHeartbeatTimestamp",
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) { param.result = System.currentTimeMillis() }
                    })
            } catch (_: Throwable) {}
            return
        }

        // Strictly block storage hooks from ever attaching inside system_server,
        // SystemUI, shared UID 1000 sub-packages, or core system packages.
        if (isCoreSystemProcessOrPackage(lpparam, pkg)) {
            return
        }

        // Only attach hooks to the primary package of an application process
        val proc = lpparam.processName ?: pkg
        if (!lpparam.isFirstApplication && proc != pkg) {
            return
        }

        // Capture early Context so ContentResolver IPC works even before AndroidAppHelper.currentApplication() is populated
        try {
            XposedHelpers.findAndHookMethod(
                android.content.ContextWrapper::class.java,
                "attachBaseContext",
                android.content.Context::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val ctx = param.args.firstOrNull() as? android.content.Context ?: return
                        val firstCapture = (capturedContext == null)
                        if (firstCapture) {
                            capturedContext = ctx
                        }
                        if (!storageHooksAttachedInProcess.get()) {
                            if (firstCapture || param.thisObject is android.app.Application) {
                                val ruleAfterContext = resolveRuleForPackage(pkg)
                                if (ruleAfterContext.isIsolated) {
                                    attachAllIsolationHooksIfNeeded(lpparam, pkg, ruleAfterContext)
                                }
                            }
                        } else if (firstCapture) {
                            copyExecutor.execute {
                                try {
                                    callProvider(IsoVaultConfigProvider.METHOD_CHECK_ISOLATED, pkg, null)
                                } catch (_: Throwable) {}
                            }
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        val rule = resolveRuleForPackage(pkg)
        if (!rule.isIsolated) {
            XposedBridge.log("[IsoVault] Skipping storage hooks for $pkg (not isolated in Hollow Mount)")
            return
        }

        attachAllIsolationHooksIfNeeded(lpparam, pkg, rule)
    }

    private fun attachAllIsolationHooksIfNeeded(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String,
        rule: IsolationRuleManager.AppRule
    ) {
        if (!storageHooksAttachedInProcess.compareAndSet(false, true)) {
            return
        }

        XposedBridge.log("[IsoVault] >>> ACTIVATING FULL ISOLATION FOR: $pkg (Mode: ${rule.mode}) <<<")
        Log.i(TAG, "[IsoVault] Activating full isolation for $pkg (Mode: ${rule.mode})")

        try {
            try { android.system.Os.umask(0) } catch (_: Throwable) {}
            attachMediaStoreAndProviderHooks(lpparam, pkg)
            attachPickerInterceptorHooks(lpparam, pkg)
            attachSnapchatAndGallerySqliteHooks(lpparam, pkg)
            attachFileHooks(lpparam, pkg, rule)
            attachLowLevelOsHooks(lpparam, pkg, rule)
            attachEnvironmentHooks(lpparam, pkg, rule)
            if (resolveActiveContext() != null) {
                copyExecutor.execute {
                    try {
                        callProvider(IsoVaultConfigProvider.METHOD_CHECK_ISOLATED, pkg, null)
                    } catch (_: Throwable) {}
                }
            }
        } catch (t: Throwable) {
            XposedBridge.log("[IsoVault] Error attaching hooks to $pkg: ${t.message}")
            Log.e(TAG, "Error attaching hooks to $pkg", t)
        }
    }

    private fun computeDeterministicMediaId(file: File): Long {
        val pathNorm = file.absolutePath.replace("\\", "/")
        var h = 1125899906842597L
        for (ch in pathNorm) {
            h = 31L * h + ch.code.toLong()
        }
        // Keep within positive 31-bit signed Int range [100_000_000, 999_999_999]
        // so apps calling cursor.getInt(_ID) or cursor.getLong(_ID) both receive the exact same ID.
        return (kotlin.math.abs(h) % 900_000_000L) + 100_000_000L
    }

    private fun registerSandboxMedia(file: File): Long {
        val id = computeDeterministicMediaId(file)
        virtualMediaMap[id] = file
        val volumes = listOf("external", "external_primary")
        for (vol in volumes) {
            virtualUriMap["content://media/$vol/images/media/$id"] = file
            virtualUriMap["content://media/$vol/video/media/$id"] = file
            virtualUriMap["content://media/$vol/audio/media/$id"] = file
            virtualUriMap["content://media/$vol/downloads/$id"] = file
            virtualUriMap["content://media/$vol/file/$id"] = file
        }
        return id
    }

    private fun resolveSandboxFileForUri(uri: Uri, sandboxRoot: File, pkg: String): File? {
        val uriStr = uri.toString()
        val cleanUriStr = uriStr.substringBefore('?')
        virtualUriMap[uriStr]?.let { return it }
        virtualUriMap[cleanUriStr]?.let { return it }

        val singleId = uri.lastPathSegment?.toLongOrNull()
        if (singleId != null) {
            virtualMediaMap[singleId]?.let { return it }
            // Cold-lookup fallback if virtualMediaMap was not populated yet in this process
            val scanned = collectAllSandboxMedia(sandboxRoot, pkg, "all")
            for (entry in scanned) {
                val id = registerSandboxMedia(entry.file)
                if (id == singleId) return entry.file
            }
        }

        if (uri.scheme?.lowercase() == "file") {
            val p = uri.path ?: return null
            if (isSandboxOrInterceptedPath(pkg, p)) {
                return resolveSandboxTargetForPath(sandboxRoot, p)
            }
        }
        return null
    }

    private fun resolveActiveContext(): android.content.Context? {
        return AndroidAppHelper.currentApplication() ?: capturedContext
    }

    private fun resolveRuleForPackage(pkg: String): IsolationRuleManager.AppRule {
        val now = System.currentTimeMillis()
        val existing = cachedRule
        val hasCtx = resolveActiveContext() != null
        if (existing != null &&
            existing.packageName == pkg &&
            (cachedRuleAuthoritative || !hasCtx) &&
            (now - lastRuleFetchMs) < 5000L
        ) {
            return existing
        }

        val resolved = fetchRuleInternal(pkg)
        cachedRule = resolved
        lastRuleFetchMs = now
        return resolved
    }

    private fun fetchRuleInternal(pkg: String): IsolationRuleManager.AppRule {
        // 1. Try XSharedPreferences FIRST (fast in-process memory read, zero Binder IPC)
        try {
            val prefs = xSharedPrefs ?: XSharedPreferences(MODULE_PKG, IsolationRuleManager.PREFS_NAME).also {
                xSharedPrefs = it
            }
            prefs.reload()
            val storedFolder = prefs.getString(IsolationRuleManager.KEY_BASE_FOLDER_NAME, null)
            if (!storedFolder.isNullOrBlank()) {
                IsolationRuleManager.updateActiveBaseFolderNameInMemory(storedFolder)
            }
            if (prefs.getBoolean("${pkg}_configured", false)) {
                val explicitlyDisabled = prefs.getBoolean("${pkg}_explicitly_disabled", false)
                val isolated = prefs.getBoolean("${pkg}_isolated", false) && !explicitlyDisabled
                val modeStr = prefs.getString("${pkg}_mode", "SHARED_WORKSPACE") ?: "SHARED_WORKSPACE"
                val mode = IsolationMode.fromStoredName(modeStr, IsolationMode.SHARED_WORKSPACE)
                val pollution = prefs.getBoolean("${pkg}_pollution", false)
                val whitelistStr = prefs.getString("${pkg}_whitelist", "") ?: ""
                val whitelist = whitelistStr.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
                val allowPicker = prefs.getBoolean("${pkg}_picker_allow", true)
                val picker = if (allowPicker) PickerPolicy.ALLOW else PickerPolicy.BLOCK
                cachedRuleAuthoritative = true
                return IsolationRuleManager.AppRule(pkg, isolated, mode, pollution, whitelist, picker)
            } else if (prefs.all.isNotEmpty()) {
                // Shared preferences reloaded cleanly and app is not configured in Hollow Mount
                cachedRuleAuthoritative = true
                return IsolationRuleManager.AppRule(
                    packageName = pkg,
                    isIsolated = false,
                    mode = IsolationMode.SHARED_WORKSPACE,
                    blockRootPollution = false,
                    whitelistedFolders = emptySet()
                )
            }
        } catch (_: Throwable) {}

        // 2. Fallback: live IPC call to IsoVaultConfigProvider
        try {
            val ctx = resolveActiveContext()
            if (ctx != null) {
                val bundle = ctx.contentResolver.call(
                    Uri.parse(PROVIDER_URI),
                    "check_isolated",
                    pkg,
                    null
                )
                if (bundle != null) {
                    val baseFolder = bundle.getString("baseFolderName")
                    if (!baseFolder.isNullOrBlank()) {
                        IsolationRuleManager.updateActiveBaseFolderNameInMemory(baseFolder)
                    }
                    cachedRuleAuthoritative = true
                    if (bundle.getBoolean("isConfigured", false)) {
                        val explicitlyDisabled = bundle.getBoolean("explicitlyDisabled", false)
                        val isolated = bundle.getBoolean("isIsolated", false) && !explicitlyDisabled
                        val modeStr = bundle.getString("mode", "SHARED_WORKSPACE") ?: "SHARED_WORKSPACE"
                        val mode = IsolationMode.fromStoredName(modeStr, IsolationMode.SHARED_WORKSPACE)
                        val pollution = bundle.getBoolean("blockPollution", false)
                        val whitelistStr = bundle.getString("whitelistedFolders", "") ?: ""
                        val whitelist = whitelistStr.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
                        val picker = parsePickerPolicy(bundle.getString("pickerPolicy"))
                        return IsolationRuleManager.AppRule(pkg, isolated, mode, pollution, whitelist, picker)
                    } else {
                        return IsolationRuleManager.AppRule(
                            packageName = pkg,
                            isIsolated = false,
                            mode = IsolationMode.SHARED_WORKSPACE,
                            blockRootPollution = false,
                            whitelistedFolders = emptySet()
                        )
                    }
                }
            }
        } catch (_: Throwable) {}

        // 3. Default: Apps enabled in LSPosed scope that are not isolated inside Hollow Mount
        // MUST NEVER be isolated by default.
        return IsolationRuleManager.AppRule(
            packageName = pkg,
            isIsolated = false,
            mode = IsolationMode.SHARED_WORKSPACE,
            blockRootPollution = false,
            whitelistedFolders = emptySet()
        )
    }

    private fun parsePickerPolicy(name: String?): PickerPolicy =
        try { PickerPolicy.valueOf(name ?: "ALLOW") } catch (_: IllegalArgumentException) { PickerPolicy.ALLOW }

    /**
     * Cancels a picker the app tried to open: the app is told the user backed out, exactly as if
     * they had pressed back in the picker.
     */
    private fun cancelPicker(activity: Activity, requestCode: Int) {
        Handler(Looper.getMainLooper()).post {
            try {
                XposedHelpers.callMethod(
                    activity,
                    "onActivityResult",
                    arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Intent::class.java),
                    requestCode,
                    Activity.RESULT_CANCELED,
                    null
                )
            } catch (t: Throwable) {
                XposedBridge.log("[IsoVault] Could not deliver picker cancel: ${t.message}")
            }
        }
    }

    private fun isGalleryWhitelisted(rule: IsolationRuleManager.AppRule): Boolean {
        return rule.whitelistedFolders.any {
            it.equals("DCIM", ignoreCase = true) ||
                it.equals("Pictures", ignoreCase = true) ||
                it.equals("Camera", ignoreCase = true) ||
                it.equals("All", ignoreCase = true)
        }
    }

    private fun isMediaOrExternalDocumentUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: ""
        if (scheme == "file") {
            val path = uri.path ?: return false
            return isSandboxOrInterceptedPath("", path)
        }
        if (scheme != "content") return false
        val auth = uri.authority?.lowercase() ?: return false
        return auth in MEDIA_AUTHORITIES || auth.startsWith("com.google.android.apps.photos")
    }

    private fun isMediaFile(file: File): Boolean {
        val ext = file.extension.lowercase()
        return ext in setOf(
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif",
            "mp4", "mkv", "3gp", "webm", "avi", "mov", "m4v",
            "mp3", "m4a", "wav", "ogg", "oga", "opus", "aac", "flac", "amr",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "txt", "csv", "rtf", "json", "xml", "zip", "rar", "7z", "apk", "vcf"
        )
    }

    private class MediaProbe(val width: Int?, val height: Int?, val durationMs: Long?)

    private val probeCache = ConcurrentHashMap<String, MediaProbe>()

    /**
     * Reads the real dimensions / duration of a sandbox media file (directly when readable,
     * falling back to Provider ParcelFileDescriptor when scoped storage restricts cross-UID reads).
     */
    private fun probeMedia(
        pkg: String,
        file: File,
        sizeBytes: Long,
        lastModifiedMs: Long,
        mime: String
    ): MediaProbe {
        val key = "${file.absolutePath}|$lastModifiedMs|$sizeBytes"
        probeCache[key]?.let { return it }
        val rel = IsolationRuleManager.extractRelative(file.absolutePath)
        val probe = try {
            if (file.exists() && file.canRead()) {
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        MediaProbe(
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull(),
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull(),
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                        )
                    } finally {
                        retriever.release()
                    }
                } else {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                    MediaProbe(
                        opts.outWidth.takeIf { it > 0 },
                        opts.outHeight.takeIf { it > 0 },
                        null
                    )
                }
            } else {
                val pfd = openProviderPfd(pkg, rel, "r")
                if (pfd != null) {
                    pfd.use { descriptor ->
                        if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                            val retriever = MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(descriptor.fileDescriptor)
                                MediaProbe(
                                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull(),
                                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull(),
                                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                                )
                            } finally {
                                retriever.release()
                            }
                        } else {
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFileDescriptor(descriptor.fileDescriptor, null, opts)
                            MediaProbe(
                                opts.outWidth.takeIf { it > 0 },
                                opts.outHeight.takeIf { it > 0 },
                                null
                            )
                        }
                    }
                } else {
                    MediaProbe(null, null, null)
                }
            }
        } catch (_: Throwable) {
            MediaProbe(null, null, null)
        }
        if (probeCache.size > 2000) probeCache.clear()
        probeCache[key] = probe
        return probe
    }

    private fun getMimeTypeFromExtension(ext: String, file: File? = null): String {
        val clean = ext.lowercase().trimStart('.')
        val mapped = when (clean) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "avif" -> "image/avif"
            "svg" -> "image/svg+xml"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "3gp" -> "video/3gpp"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/x-wav"
            "ogg", "oga" -> "audio/ogg"
            "opus" -> "audio/opus"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "amr" -> "audio/amr"
            "pdf" -> "application/pdf"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "txt", "log", "md" -> "text/plain"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "xml" -> "text/xml"
            "html", "htm" -> "text/html"
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "apk" -> "application/vnd.android.package-archive"
            "vcf" -> "text/x-vcard"
            else -> {
                android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(clean)
            }
        }
        if (!mapped.isNullOrBlank()) return mapped
        if (file != null && file.exists() && file.canRead()) {
            sniffMimeTypeFromFileHeader(file)?.let { return it }
        }
        return "application/octet-stream"
    }

    private fun sniffMimeTypeFromFileHeader(file: File): String? {
        return try {
            val header = ByteArray(16)
            val read = FileInputStream(file).use { it.read(header) }
            if (read < 4) return null
            val b0 = header[0].toInt() and 0xFF
            val b1 = header[1].toInt() and 0xFF
            val b2 = header[2].toInt() and 0xFF
            val b3 = header[3].toInt() and 0xFF
            when {
                b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF -> "image/jpeg"
                b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47 -> "image/png"
                b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38 -> "image/gif"
                b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 && read >= 12 &&
                    header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() -> "image/webp"
                read >= 8 && header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                    header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte() -> "video/mp4"
                b0 == 0x1A && b1 == 0x45 && b2 == 0xDF && b3 == 0xA3 -> "video/x-matroska"
                (b0 == 0x49 && b1 == 0x44 && b2 == 0x33) || (b0 == 0xFF && (b1 and 0xE0) == 0xE0) -> "audio/mpeg"
                b0 == 0x4F && b1 == 0x67 && b2 == 0x67 && b3 == 0x53 -> "audio/ogg"
                b0 == 0x25 && b1 == 0x50 && b2 == 0x44 && b3 == 0x46 -> "application/pdf"
                b0 == 0x50 && b1 == 0x4B && b2 == 0x03 && b3 == 0x04 -> "application/zip"
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isVideoFile(file: File): Boolean {
        val ext = file.extension.lowercase()
        return ext == "mp4" || ext == "mkv" || ext == "webm" || ext == "mov" ||
               ext == "3gp" || ext == "avi" || ext == "flv" || ext == "ts" || ext == "m4v"
    }

    private fun decodeMediaThumbnail(
        file: File,
        requestedSize: android.util.Size? = null,
        pkg: String = ""
    ): android.graphics.Bitmap? {
        val isVideo = isVideoFile(file)
        if (file.exists() && file.canRead()) {
            if (isVideo) {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        val size = requestedSize ?: android.util.Size(512, 512)
                        android.media.ThumbnailUtils.createVideoThumbnail(file, size, null)?.let { return it }
                    }
                } catch (_: Throwable) {}
                try {
                    @Suppress("DEPRECATION")
                    android.media.ThumbnailUtils.createVideoThumbnail(file.absolutePath, MediaStore.Images.Thumbnails.MINI_KIND)?.let { return it }
                } catch (_: Throwable) {}
                try {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        val bmp = retriever.getFrameAtTime(1000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: retriever.getFrameAtTime()
                        if (bmp != null) return bmp
                    } finally {
                        try { retriever.release() } catch (_: Throwable) {}
                    }
                } catch (_: Throwable) {}
            } else {
                try {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                    val width = opts.outWidth
                    val height = opts.outHeight
                    val targetDim = requestedSize?.let { maxOf(it.width, it.height) } ?: 512
                    var sample = 1
                    while ((width / sample) > targetDim * 2 || (height / sample) > targetDim * 2) {
                        sample *= 2
                    }
                    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeFile(file.absolutePath, decodeOpts)?.let { return it }
                } catch (_: Throwable) {
                    BitmapFactory.decodeFile(file.absolutePath)?.let { return it }
                }
            }
        }

        // Cross-UID fallback via IsoVaultConfigProvider ParcelFileDescriptor
        if (pkg.isNotEmpty()) {
            val rel = IsolationRuleManager.extractRelative(file.absolutePath)
            if (rel.isNotEmpty()) {
                try {
                    openProviderPfd(pkg, rel, "r")?.use { pfd ->
                        if (isVideo) {
                            val retriever = MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(pfd.fileDescriptor)
                                val bmp = retriever.getFrameAtTime(1000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                    ?: retriever.getFrameAtTime()
                                if (bmp != null) return bmp
                            } finally {
                                try { retriever.release() } catch (_: Throwable) {}
                            }
                        } else {
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, opts)
                            val width = opts.outWidth
                            val height = opts.outHeight
                            val targetDim = requestedSize?.let { maxOf(it.width, it.height) } ?: 512
                            var sample = 1
                            while ((width / sample) > targetDim * 2 || (height / sample) > targetDim * 2) {
                                sample *= 2
                            }
                            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                            return BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, decodeOpts)
                        }
                    }
                } catch (_: Throwable) {}
            }
        }
        return null
    }

    private fun guessExtension(uri: Uri): String {
        val path = uri.path ?: ""
        val last = path.substringAfterLast('/')
        if (last.contains('.')) {
            val ext = last.substringAfterLast('.').lowercase()
            if (ext.length in 2..4) return ext
        }
        val uriStr = uri.toString().lowercase()
        return when {
            uriStr.contains("video") -> "mp4"
            uriStr.contains("audio") -> "mp3"
            else -> "jpg"
        }
    }

    private data class SandboxMediaEntry(
        val file: File,
        val sizeBytes: Long,
        val lastModifiedMs: Long
    )

    private fun collectAllSandboxMedia(
        sandboxRoot: File,
        pkg: String,
        filterType: String
    ): List<SandboxMediaEntry> {
        val byPath = LinkedHashMap<String, SandboxMediaEntry>()
        val seenNameAndSize = HashSet<String>()

        // 1. Direct filesystem scan of the hidden sandbox directory (/storage/emulated/0/Download/.HollowMount/...)
        val searchDirs = listOf(
            File(sandboxRoot, "DCIM"),
            File(sandboxRoot, "Pictures"),
            File(sandboxRoot, "Movies"),
            File(sandboxRoot, "Download"),
            File(sandboxRoot, "Downloads"),
            File(sandboxRoot, "Music"),
            File(sandboxRoot, "Android/media/$pkg"),
            sandboxRoot
        )
        for (dir in searchDirs) {
            if (dir.exists()) {
                try {
                    dir.walkTopDown()
                        .onEnter { d -> !IsolationRuleManager.shouldSkipMediaScanDirectory(d, sandboxRoot) }
                        .maxDepth(8)
                        .filter { f ->
                            IsolationRuleManager.shouldIncludeMediaFile(f, sandboxRoot) &&
                                isMediaFile(f)
                        }
                        .filter { f ->
                            val ext = f.extension.lowercase()
                            when (filterType) {
                                "image" -> ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
                                "video" -> ext in setOf("mp4", "mkv", "3gp", "webm", "avi", "mov", "m4v")
                                "audio" -> ext in setOf("mp3", "m4a", "wav", "ogg", "oga", "opus", "aac", "flac", "amr")
                                else -> true
                            }
                        }
                        .take(250)
                        .forEach { f ->
                            val sz = f.length()
                            val dedupKey = "${f.name.lowercase()}|$sz"
                            if (!byPath.containsKey(f.absolutePath) && seenNameAndSize.add(dedupKey)) {
                                byPath[f.absolutePath] = SandboxMediaEntry(f, sz, f.lastModified())
                            }
                        }
                } catch (_: Throwable) {}
            }
        }

        // 2. Also merge any files from IsoVaultConfigProvider that Android 11-16 FUSE might hide from cross-UID listing
        try {
            val bundle = callProvider(
                IsoVaultConfigProvider.METHOD_LIST_MEDIA_SANDBOX,
                pkg,
                Bundle().apply { putString("filterType", filterType) }
            )
            val relPaths = bundle?.getStringArrayList("relPaths")
            val sizes = bundle?.getLongArray("sizes")
            val modifieds = bundle?.getLongArray("modifieds")
            if (relPaths != null && sizes != null && modifieds != null) {
                for (i in relPaths.indices) {
                    val sz = sizes.getOrElse(i) { 0L }
                    if (sz <= 0L) continue
                    val cleanRel = IsolationRuleManager.sanitizeRelative(relPaths[i])
                    if (cleanRel.isEmpty()) continue
                    val f = File(sandboxRoot, cleanRel)
                    // Exclude Sent/, Private/, hidden dot-folders, Stickers, Voice Notes
                    val segments = cleanRel.split('/')
                    var skipSegment = false
                    for (sIdx in 0 until segments.size - 1) {
                        val seg = segments[sIdx].trim()
                        if (seg.startsWith(".") ||
                            seg.equals("Sent", ignoreCase = true) ||
                            seg.equals("Private", ignoreCase = true) ||
                            seg.contains("Stickers", ignoreCase = true) ||
                            seg.contains("Voice Notes", ignoreCase = true)
                        ) {
                            skipSegment = true
                            break
                        }
                    }
                    if (skipSegment) continue
                    val dedupKey = "${f.name.lowercase()}|$sz"
                    if (!byPath.containsKey(f.absolutePath) && seenNameAndSize.add(dedupKey)) {
                        byPath[f.absolutePath] = SandboxMediaEntry(
                            file = f,
                            sizeBytes = sz,
                            lastModifiedMs = modifieds.getOrElse(i) { System.currentTimeMillis() }
                        )
                    }
                }
            }
        } catch (_: Throwable) {}

        return byPath.values.sortedByDescending { it.lastModifiedMs }
    }

    private fun callProvider(method: String, pkg: String, extras: Bundle? = null): Bundle? {
        return try {
            val ctx = resolveActiveContext() ?: return null
            ctx.contentResolver.call(Uri.parse(PROVIDER_URI), method, pkg, extras)
        } catch (_: Throwable) {
            null
        }
    }

    private fun openProviderPfd(pkg: String, relativePath: String, mode: String): ParcelFileDescriptor? {
        return try {
            val ctx = resolveActiveContext() ?: return null
            val uri = IsoVaultConfigProvider.buildSandboxFileUri(pkg, relativePath)
            ctx.contentResolver.openFileDescriptor(uri, mode)
        } catch (_: Throwable) {
            null
        }
    }

    private fun relativeToSandbox(sandboxRoot: File, targetFile: File): String {
        val rootPath = sandboxRoot.absolutePath.trimEnd('/')
        val filePath = targetFile.absolutePath
        return if (filePath.startsWith("$rootPath/")) {
            IsolationRuleManager.sanitizeRelative(filePath.removePrefix("$rootPath/"))
        } else {
            IsolationRuleManager.extractRelative(filePath)
        }
    }

    private val NUMERIC_MEDIA_COLUMNS = setOf(
        "_id", "id", "_size", "size", "date_added", "date_modified", "datetaken",
        "width", "height", "orientation", "bucket_id", "duration", "media_type",
        "is_pending", "is_trashed", "is_favorite", "generation_added", "generation_modified",
        "is_drm", "parent", "format", "storage_id"
    )

    private fun normalizeSelectionPaths(text: String, sandboxRoot: File): String {
        val rootPath = sandboxRoot.absolutePath.trimEnd('/')
        var out = text
            .replace("/sdcard/", "$rootPath/")
            .replace("/storage/self/primary/", "$rootPath/")
        if (!out.contains(rootPath) && out.contains("/storage/emulated/0/")) {
            out = out.replace("/storage/emulated/0/", "$rootPath/")
        }
        return out
    }

    private fun attachMediaStoreAndProviderHooks(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String
    ) {
        // A0. ContentResolver.getType & ContentProviderClient.getType
        // Crucial for WhatsApp MediaPreviewActivity: without this, system MediaProvider returns null
        // for virtual sandbox IDs, causing WhatsApp to abort with "Something went wrong".
        val mediaGetTypeHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val uri = param.args.firstOrNull { it is Uri } as? Uri ?: return
                if (!isMediaOrExternalDocumentUri(uri)) return

                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated) return
                    val uriStr = uri.toString()
                    if (userAllowedUris.containsKey(uriStr) || userAllowedUris.containsKey(uriStr.substringBefore('?'))) {
                        return
                    }
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val targetFile = resolveSandboxFileForUri(uri, sandboxRoot, pkg)
                    if (targetFile != null) {
                        param.result = getMimeTypeFromExtension(targetFile.extension.lowercase(), targetFile)
                        return
                    }
                    val uriLower = uriStr.lowercase()
                    if (uriLower.contains("/images/")) {
                        param.result = "image/jpeg"
                    } else if (uriLower.contains("/video/")) {
                        param.result = "video/mp4"
                    } else if (uriLower.contains("/audio/")) {
                        param.result = "audio/mp4"
                    }
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }
        try {
            XposedBridge.hookAllMethods(ContentResolver::class.java, "getType", mediaGetTypeHook)
            XposedBridge.hookAllMethods(ContentProviderClient::class.java, "getType", mediaGetTypeHook)
        } catch (_: Throwable) {}

        // A. MediaStore & ContentProvider QUERIES (Camera Roll, Categories, Pagination & Single Item Lookups)
        val mediaQueryHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return

                val uriIndex = param.args.indexOfFirst { it is Uri }
                if (uriIndex < 0) return
                val uri = param.args[uriIndex] as? Uri ?: return
                if (!isMediaOrExternalDocumentUri(uri)) return

                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated) return
                    if (isGalleryWhitelisted(rule)) return
                    val rawUriStr = uri.toString()
                    if (userAllowedUris.containsKey(rawUriStr) || userAllowedUris.containsKey(rawUriStr.substringBefore('?'))) {
                        return
                    }

                    val requestedProjection = param.args.getOrNull(uriIndex + 1) as? Array<*>
                    val mergedColumns = LinkedHashSet<String>()
                    requestedProjection?.forEach { col ->
                        if (col is String && col.isNotBlank()) mergedColumns.add(col)
                    }
                    DEFAULT_MEDIA_COLUMNS.forEach { mergedColumns.add(it) }

                    // Blank Gallery (FAKE_EMPTY): always return 0 media items
                    if (rule.mode == IsolationMode.FAKE_EMPTY) {
                        param.result = SafeEmptyMatrixCursor(mergedColumns.toTypedArray())
                        return
                    }

                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val uriStrLower = uri.toString().lowercase()
                    val singleId = uri.lastPathSegment?.toLongOrNull()

                    // Parse selection, selectionArgs, sortOrder, limit, and offset from both
                    // classic (String, String[], String) args and Android 10-16 Bundle queryArgs
                    val arg2 = param.args.getOrNull(uriIndex + 2)
                    val queryArgsBundle = (arg2 as? Bundle) ?: (param.args.firstOrNull { it is Bundle } as? Bundle)
                    var rawSelection: String? = (arg2 as? String)
                        ?: queryArgsBundle?.getString("android:query-arg-sql-selection")
                    var rawSelectionArgs: Array<String>? = ((param.args.getOrNull(uriIndex + 3) as? Array<*>)
                        ?.mapNotNull { it?.toString() }
                        ?.toTypedArray())
                        ?: queryArgsBundle?.getStringArray("android:query-arg-sql-selection-args")
                    var rawSortOrder: String? = (param.args.getOrNull(uriIndex + 4) as? String)
                        ?: queryArgsBundle?.getString("android:query-arg-sql-sort-order")

                    if (rawSortOrder.isNullOrBlank() && queryArgsBundle != null) {
                        val sortCols = queryArgsBundle.getStringArray("android:query-arg-sort-columns")
                        if (!sortCols.isNullOrEmpty()) {
                            val dir = if (queryArgsBundle.getInt("android:query-arg-sort-direction", 1) == 1) "DESC" else "ASC"
                            rawSortOrder = "${sortCols.joinToString(", ")} $dir"
                        }
                    }

                    var limit: Int? = queryArgsBundle?.getInt("android:query-arg-limit", -1)?.takeIf { it >= 0 }
                    var offset: Int = queryArgsBundle?.getInt("android:query-arg-offset", 0)?.coerceAtLeast(0) ?: 0

                    uri.getQueryParameter("limit")?.let { limParam ->
                        if (limParam.contains(',')) {
                            val parts = limParam.split(',')
                            offset = parts[0].trim().toIntOrNull()?.coerceAtLeast(0) ?: offset
                            limit = parts.getOrNull(1)?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: limit
                        } else {
                            limit = limParam.trim().toIntOrNull()?.coerceAtLeast(0) ?: limit
                        }
                    }
                    uri.getQueryParameter("offset")?.toIntOrNull()?.let { offset = it.coerceAtLeast(0) }

                    var cleanSortOrder = rawSortOrder ?: ""
                    if (cleanSortOrder.contains("LIMIT", ignoreCase = true)) {
                        val limitOffsetRegex = Regex("""(?i)\bLIMIT\s+(\d+)\s+OFFSET\s+(\d+)\b""")
                        val limitCommaRegex = Regex("""(?i)\bLIMIT\s+(\d+)\s*,\s*(\d+)\b""")
                        val limitOnlyRegex = Regex("""(?i)\bLIMIT\s+(\d+)\b""")
                        when {
                            limitOffsetRegex.containsMatchIn(cleanSortOrder) -> {
                                val m = limitOffsetRegex.find(cleanSortOrder)!!
                                limit = m.groupValues[1].toIntOrNull() ?: limit
                                offset = m.groupValues[2].toIntOrNull() ?: offset
                                cleanSortOrder = cleanSortOrder.replace(limitOffsetRegex, "").trim()
                            }
                            limitCommaRegex.containsMatchIn(cleanSortOrder) -> {
                                val m = limitCommaRegex.find(cleanSortOrder)!!
                                offset = m.groupValues[1].toIntOrNull() ?: offset
                                limit = m.groupValues[2].toIntOrNull() ?: limit
                                cleanSortOrder = cleanSortOrder.replace(limitCommaRegex, "").trim()
                            }
                            limitOnlyRegex.containsMatchIn(cleanSortOrder) -> {
                                val m = limitOnlyRegex.find(cleanSortOrder)!!
                                limit = m.groupValues[1].toIntOrNull() ?: limit
                                cleanSortOrder = cleanSortOrder.replace(limitOnlyRegex, "").trim()
                            }
                        }
                    }

                    val mediaEntries = mutableListOf<SandboxMediaEntry>()
                    val directTarget = resolveSandboxFileForUri(uri, sandboxRoot, pkg)

                    if (directTarget != null) {
                        if (directTarget.exists() && directTarget.length() > 0L) {
                            mediaEntries.add(
                                SandboxMediaEntry(
                                    directTarget,
                                    directTarget.length(),
                                    directTarget.lastModified()
                                )
                            )
                        } else {
                            val rel = relativeToSandbox(sandboxRoot, directTarget)
                            val stat = callProvider(
                                IsoVaultConfigProvider.METHOD_STAT_SANDBOX,
                                pkg,
                                Bundle().apply { putString("rel", rel) }
                            )
                            if (stat?.getBoolean("exists", false) == true) {
                                mediaEntries.add(
                                    SandboxMediaEntry(
                                        directTarget,
                                        stat.getLong("length", 0L),
                                        stat.getLong("lastModified", System.currentTimeMillis())
                                    )
                                )
                            }
                        }
                    } else if (singleId == null) {
                        val filterType = when {
                            uriStrLower.contains("/images/") -> "image"
                            uriStrLower.contains("/video/") -> "video"
                            uriStrLower.contains("/audio/") -> "audio"
                            else -> "all"
                        }
                        mediaEntries.addAll(collectAllSandboxMedia(sandboxRoot, pkg, filterType))
                    }

                    if (mediaEntries.isEmpty()) {
                        param.result = SafeEmptyMatrixCursor(mergedColumns.toTypedArray())
                        return
                    }

                    // Build full column map per item and evaluate the caller's exact SQL WHERE, ORDER BY, LIMIT, OFFSET
                    val columnsList = mergedColumns.toList()
                    val rowsById = LinkedHashMap<Long, Array<Any?>>()

                    android.database.sqlite.SQLiteDatabase.create(null).use { memDb ->
                        val colDefs = LinkedHashSet<String>()
                        DEFAULT_MEDIA_COLUMNS.forEach { colDefs.add(it) }
                        columnsList.forEach { col ->
                            if (col.matches(Regex("^[a-zA-Z0-9_]+$"))) colDefs.add(col)
                        }
                        val createColsSql = colDefs.joinToString(", ") { col ->
                            val type = if (col in NUMERIC_MEDIA_COLUMNS) "INTEGER" else "TEXT"
                            "\"$col\" $type"
                        }
                        memDb.execSQL("CREATE TABLE media_items ($createColsSql)")

                        memDb.beginTransaction()
                        try {
                            for (entry in mediaEntries.distinctBy { it.file.absolutePath }) {
                                val file = entry.file
                                val virtualId = registerSandboxMedia(file)
                                val ext = file.extension.lowercase()
                                val mime = getMimeTypeFromExtension(ext, file)
                                val isVideo = mime.startsWith("video/")
                                val isAudio = mime.startsWith("audio/")
                                val isImage = mime.startsWith("image/")
                                val defaultBucket = when {
                                    isImage -> "Pictures"
                                    isVideo -> "Movies"
                                    isAudio -> "Music"
                                    else -> "Download"
                                }
                                val probe = probeMedia(pkg, file, entry.sizeBytes, entry.lastModifiedMs, mime)
                                val rawRelDir = try {
                                    file.parentFile?.relativeToOrSelf(sandboxRoot)?.path?.replace("\\", "/")?.trim('/') ?: ""
                                } catch (_: Throwable) { "" }
                                val relDir = if (rawRelDir.isEmpty() || rawRelDir == ".") defaultBucket else rawRelDir
                                val rawBucketName = file.parentFile?.name ?: defaultBucket
                                val bucketName = if (file.parentFile?.absolutePath == sandboxRoot.absolutePath || rawBucketName.isBlank()) {
                                    defaultBucket
                                } else {
                                    rawBucketName
                                }
                                val dateSec = entry.lastModifiedMs / 1000L

                                val row = arrayOfNulls<Any>(columnsList.size)
                                val cv = ContentValues()

                                for (col in colDefs) {
                                    val value: Any? = when (col) {
                                        "_id", "id" -> virtualId
                                        "_data", "data" -> file.absolutePath
                                        "_display_name", "display_name" -> file.name
                                        "_size", "size" -> entry.sizeBytes
                                        "mime_type" -> mime
                                        "date_added" -> dateSec
                                        "date_modified" -> dateSec
                                        "datetaken" -> entry.lastModifiedMs
                                        "width" -> probe.width ?: 1080
                                        "height" -> probe.height ?: 1920
                                        "orientation" -> 0
                                        "bucket_id" -> relDir.hashCode()
                                        "bucket_display_name" -> bucketName
                                        "relative_path" -> if (relDir.endsWith("/")) relDir else "$relDir/"
                                        "duration" -> probe.durationMs ?: 0L
                                        "media_type" -> when {
                                            isVideo -> 3
                                            isAudio -> 2
                                            isImage -> 1
                                            else -> 6
                                        }
                                        "is_pending" -> 0
                                        "is_trashed" -> 0
                                        "is_favorite" -> 0
                                        "generation_added" -> dateSec
                                        "generation_modified" -> dateSec
                                        "volume_name" -> "external_primary"
                                        "owner_package_name" -> pkg
                                        "title" -> file.nameWithoutExtension
                                        "album" -> bucketName
                                        "artist" -> "<unknown>"
                                        "resolution" -> "${probe.width ?: 1080}x${probe.height ?: 1920}"
                                        "is_drm" -> 0
                                        "parent" -> 0
                                        "format" -> if (isVideo) 0xB981 else if (isAudio) 0x3009 else 0x3801
                                        "storage_id" -> 0x00010001
                                        else -> null
                                    }
                                    when (value) {
                                        is Long -> cv.put(col, value)
                                        is Int -> cv.put(col, value)
                                        is String -> cv.put(col, value)
                                        null -> cv.putNull(col)
                                    }
                                }

                                columnsList.forEachIndexed { idx, col ->
                                    row[idx] = cv.get(col)
                                }
                                rowsById[virtualId] = row
                                memDb.insert("media_items", null, cv)
                            }
                            memDb.setTransactionSuccessful()
                        } finally {
                            memDb.endTransaction()
                        }

                        val normalizedSelection = rawSelection?.let { normalizeSelectionPaths(it, sandboxRoot) }
                        val normalizedArgs = rawSelectionArgs?.map { normalizeSelectionPaths(it, sandboxRoot) }?.toTypedArray()
                        val orderBy = cleanSortOrder.ifBlank { "date_modified DESC, _id DESC" }
                        val limitClause = when {
                            limit != null -> "$offset, $limit"
                            offset > 0 -> "$offset, 1000000"
                            else -> null
                        }

                        val matchedIds = try {
                            val ids = mutableListOf<Long>()
                            memDb.query(
                                "media_items",
                                arrayOf("_id"),
                                normalizedSelection,
                                normalizedArgs,
                                null,
                                null,
                                orderBy,
                                limitClause
                            ).use { c ->
                                while (c.moveToNext()) {
                                    ids.add(c.getLong(0))
                                }
                            }
                            ids
                        } catch (_: Throwable) {
                            // Safe fallback if the caller passed proprietary SQL syntax in selection/orderBy
                            val allIds = rowsById.keys.toList()
                            val afterOffset = if (offset > 0) allIds.drop(offset) else allIds
                            if (limit != null) afterOffset.take(limit!!) else afterOffset
                        }

                        if (matchedIds.isEmpty()) {
                            param.result = SafeEmptyMatrixCursor(columnsList.toTypedArray())
                        } else {
                            val outCursor = SafeSandboxMatrixCursor(columnsList.toTypedArray())
                            for (id in matchedIds) {
                                rowsById[id]?.let { outCursor.addRow(it) }
                            }
                            param.result = outCursor
                        }
                    }
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }

        try {
            XposedBridge.hookAllMethods(ContentResolver::class.java, "query", mediaQueryHook)
            XposedBridge.hookAllMethods(ContentProviderClient::class.java, "query", mediaQueryHook)
            val proxyClass = XposedHelpers.findClass("android.content.ContentProviderProxy", null)
            XposedBridge.hookAllMethods(proxyClass, "query", mediaQueryHook)
        } catch (_: Throwable) {}

        // B. MediaStore & ContentResolver INSERT (Saving photos/videos/audio/downloads in Snapchat & WhatsApp)
        val mediaInsertHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val uri = param.args.firstOrNull { it is Uri } as? Uri ?: return
                if (!isMediaOrExternalDocumentUri(uri)) return

                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated) return
                    // View Only (READ_ONLY): actively reject media insertions instead of falling through to real storage
                    if (rule.mode == IsolationMode.READ_ONLY) {
                        param.result = null
                        return
                    }

                    val values = param.args.firstOrNull { it is ContentValues } as? ContentValues
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val uriStrLower = uri.toString().lowercase()
                    val mimeType = values?.getAsString(MediaStore.MediaColumns.MIME_TYPE)?.lowercase()
                        ?: values?.getAsString("mime_type")?.lowercase()
                        ?: ""

                    val isVideo = uriStrLower.contains("/video") || mimeType.startsWith("video/")
                    val isAudio = uriStrLower.contains("/audio") || mimeType.startsWith("audio/")
                    val isDownload = uriStrLower.contains("/download")

                    val defaultFolder = when {
                        isVideo -> "Movies"
                        isAudio -> "Music"
                        isDownload -> "Download"
                        else -> "Pictures"
                    }
                    val defaultExt = when {
                        isVideo -> "mp4"
                        isAudio -> "m4a"
                        else -> "jpg"
                    }

                    val dataColumnPath = values?.getAsString(MediaStore.MediaColumns.DATA)
                        ?: values?.getAsString("_data")

                    val targetFile = if (!dataColumnPath.isNullOrBlank()) {
                        val rel = IsolationRuleManager.extractRelative(dataColumnPath)
                        if (rel.isNotBlank()) {
                            try { IsolationRuleManager.resolveSafeChild(sandboxRoot, rel) } catch (_: Throwable) { null }
                        } else null
                    } else null

                    val resolvedTarget = targetFile ?: run {
                        val rawRelPath = values?.getAsString(MediaStore.MediaColumns.RELATIVE_PATH)
                            ?: values?.getAsString("relative_path")
                        val defaultForPkg = if (pkg.contains("whatsapp", ignoreCase = true) && !isDownload && !isAudio) {
                            val waPrefix = if (pkg == "com.whatsapp.w4b") "WhatsApp Business" else "WhatsApp"
                            val waType = if (isVideo) "Video" else "Images"
                            "Android/media/$pkg/$waPrefix/Media/$waPrefix $waType"
                        } else {
                            defaultFolder
                        }
                        val cleanRelPath = if (rawRelPath.isNullOrBlank()) {
                            defaultForPkg
                        } else {
                            val san = IsolationRuleManager.sanitizeRelative(rawRelPath).ifEmpty { defaultForPkg }
                            if (pkg.contains("whatsapp", ignoreCase = true) &&
                                (san.equals("Pictures", ignoreCase = true) ||
                                    san.equals("Pictures/WhatsApp", ignoreCase = true) ||
                                    san.equals("DCIM", ignoreCase = true) ||
                                    san.equals("DCIM/Camera", ignoreCase = true))
                            ) {
                                defaultForPkg
                            } else {
                                san
                            }
                        }
                        val rawName = values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
                            ?: values?.getAsString("_display_name")
                            ?: "media_${System.currentTimeMillis()}.$defaultExt"
                        val safeName = IsolationRuleManager.sanitizeFileName(rawName, "media_${System.currentTimeMillis()}.$defaultExt")
                            .removePrefix(".")
                            .ifEmpty { "media_${System.currentTimeMillis()}.$defaultExt" }
                        val displayName = if (safeName.contains('.')) safeName else "$safeName.$defaultExt"

                        // If the app (e.g. WhatsApp) already wrote this file (or just captured a photo within the last
                        // 4 seconds) into its Android/media/<pkg> gallery folder and is now registering it in MediaStore,
                        // reuse that file instead of creating a duplicate second copy.
                        val nowMs = System.currentTimeMillis()
                        val existingInAppMedia = File(sandboxRoot, "Android/media/$pkg").takeIf { it.exists() }
                            ?.walkTopDown()
                            ?.onEnter { d -> !IsolationRuleManager.shouldSkipMediaScanDirectory(d, sandboxRoot) }
                            ?.maxDepth(8)
                            ?.filter { f ->
                                f.isFile &&
                                    f.length() > 0L &&
                                    IsolationRuleManager.shouldIncludeMediaFile(f, sandboxRoot) &&
                                    (f.name.equals(displayName, ignoreCase = true) ||
                                        (pkg.contains("whatsapp", ignoreCase = true) &&
                                            f.extension.equals(defaultExt, ignoreCase = true) &&
                                            kotlin.math.abs(nowMs - f.lastModified()) <= 4000L))
                            }
                            ?.maxByOrNull { it.lastModified() }

                        existingInAppMedia ?: IsolationRuleManager.resolveSafeChild(sandboxRoot, "$cleanRelPath/$displayName")
                    }

                    var createdDirect = false
                    try {
                        resolvedTarget.parentFile?.let { IsolationRuleManager.mkdirsInVault(it, sandboxRoot) }
                        if (!resolvedTarget.exists()) resolvedTarget.createNewFile()
                        createdDirect = resolvedTarget.exists()
                        if (createdDirect) {
                            IsolationRuleManager.makeWorldAccessibleInVault(resolvedTarget, sandboxRoot)
                        }
                    } catch (_: Throwable) {}
                    if (!createdDirect) {
                        val rel = relativeToSandbox(sandboxRoot, resolvedTarget)
                        callProvider(
                            IsoVaultConfigProvider.METHOD_CREATE_SANDBOX_FILE,
                            pkg,
                            Bundle().apply { putString("rel", rel) }
                        )
                    }

                    val virtualId = computeDeterministicMediaId(resolvedTarget)
                    val relCheck = try {
                        resolvedTarget.relativeTo(sandboxRoot).path.replace("\\", "/")
                    } catch (_: Throwable) {
                        IsolationRuleManager.extractRelative(resolvedTarget.absolutePath)
                    }
                    val isExcludedFolder = relCheck.split('/').dropLast(1).any { seg ->
                        val s = seg.trim()
                        s.startsWith(".") ||
                            s.equals("Sent", ignoreCase = true) ||
                            s.equals("Private", ignoreCase = true) ||
                            s.contains("Stickers", ignoreCase = true) ||
                            s.contains("Voice Notes", ignoreCase = true)
                    }
                    if (!isExcludedFolder) {
                        registerSandboxMedia(resolvedTarget)
                    }
                    val vol = if (uriStrLower.contains("external_primary")) "external_primary" else "external"
                    val resultUriStr = when {
                        isVideo -> "content://media/$vol/video/media/$virtualId"
                        isAudio -> "content://media/$vol/audio/media/$virtualId"
                        isDownload -> "content://media/$vol/downloads/$virtualId"
                        uriStrLower.contains("/file") -> "content://media/$vol/file/$virtualId"
                        else -> "content://media/$vol/images/media/$virtualId"
                    }
                    val resultUri = Uri.parse(resultUriStr)
                    virtualUriMap[resultUriStr] = resolvedTarget

                    param.result = resultUri
                    XposedBridge.log("[IsoVault] Intercepted insert in $pkg -> sandbox file: ${resolvedTarget.absolutePath}")
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }

        try {
            XposedBridge.hookAllMethods(ContentResolver::class.java, "insert", mediaInsertHook)
            XposedBridge.hookAllMethods(ContentProviderClient::class.java, "insert", mediaInsertHook)
        } catch (_: Throwable) {}

        // C. Media Streams & Descriptors (openInputStream, openOutputStream, openFileDescriptor, openAssetFileDescriptor, etc.)
        val mediaStreamAndDescriptorHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val uri = param.args.firstOrNull { it is Uri } as? Uri ?: return
                if (!isMediaOrExternalDocumentUri(uri)) return

                val methodName = param.method.name
                val uriStr = uri.toString()
                val mode = param.args.firstOrNull { it is String && it.length <= 4 } as? String ?: ""
                val isWrite = methodName.contains("OutputStream", ignoreCase = true) ||
                    mode.contains("w") || mode.contains("rw") || mode.contains("wt") || mode.contains("wa")

                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated) return
                    if (isGalleryWhitelisted(rule) && !isWrite) return

                    // View Only (READ_ONLY): strictly block any media write stream or descriptor
                    if (isWrite && rule.mode == IsolationMode.READ_ONLY) {
                        param.throwable = FileNotFoundException("Blocked write by IsoVault View Only (READ_ONLY) mode")
                        return
                    }

                    // User explicitly picked this URI via a system picker: let real ContentResolver serve it directly
                    if (!isWrite && (userAllowedUris.containsKey(uriStr) || userAllowedUris.containsKey(uriStr.substringBefore('?')))) {
                        return
                    }

                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    var targetFile = resolveSandboxFileForUri(uri, sandboxRoot, pkg)

                    if (isWrite) {
                        if (targetFile == null) {
                            val ext = guessExtension(uri)
                            val folder = when (ext) {
                                "mp4", "mkv", "mov", "3gp", "webm" -> "Movies"
                                "mp3", "m4a", "wav", "ogg", "aac" -> "Music"
                                else -> "Pictures"
                            }
                            val fileName = "saved_media_${System.currentTimeMillis()}.$ext"
                            targetFile = IsolationRuleManager.resolveSafeChild(sandboxRoot, "$folder/$fileName")
                            registerSandboxMedia(targetFile)
                            virtualUriMap[uriStr] = targetFile
                        }
                        try {
                            targetFile.parentFile?.let { IsolationRuleManager.mkdirsInVault(it, sandboxRoot) }
                            if (!targetFile.exists()) targetFile.createNewFile()
                            IsolationRuleManager.makeWorldAccessibleInVault(targetFile, sandboxRoot)
                            when (methodName) {
                                "openOutputStream" -> param.result = FileOutputStream(targetFile)
                                "openFileDescriptor", "openFile" -> {
                                    param.result = ParcelFileDescriptor.open(
                                        targetFile,
                                        ParcelFileDescriptor.MODE_READ_WRITE or
                                            ParcelFileDescriptor.MODE_CREATE or
                                            ParcelFileDescriptor.MODE_TRUNCATE
                                    )
                                }
                                else -> {
                                    val pfd = ParcelFileDescriptor.open(
                                        targetFile,
                                        ParcelFileDescriptor.MODE_READ_WRITE or
                                            ParcelFileDescriptor.MODE_CREATE or
                                            ParcelFileDescriptor.MODE_TRUNCATE
                                    )
                                    param.result = AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
                                }
                            }
                            return
                        } catch (_: Throwable) {
                            val rel = relativeToSandbox(sandboxRoot, targetFile)
                            val pfd = openProviderPfd(pkg, rel, "rwt")
                                ?: openProviderPfd(pkg, rel, "rw")
                                ?: throw FileNotFoundException("Unable to open sandbox write stream for $rel")
                            when (methodName) {
                                "openOutputStream" -> param.result = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
                                "openFileDescriptor", "openFile" -> param.result = pfd
                                else -> param.result = AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
                            }
                            return
                        }
                    }

                    // READING MEDIA: Open directly from hidden sandbox when readable, falling back to Provider IPC
                    if (targetFile != null) {
                        if (targetFile.exists() && targetFile.canRead()) {
                            try {
                                when (methodName) {
                                    "openInputStream" -> param.result = FileInputStream(targetFile)
                                    "loadThumbnail" -> {
                                        val sizeArg = param.args.firstOrNull { it is android.util.Size } as? android.util.Size
                                        decodeMediaThumbnail(targetFile, sizeArg, pkg)?.let { bmp ->
                                            param.result = bmp
                                        }
                                    }
                                    "openFileDescriptor", "openFile" -> {
                                        param.result = ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
                                    }
                                    "openTypedAssetFileDescriptor" -> {
                                        val mimeFilter = param.args.getOrNull(1) as? String
                                        if (mimeFilter != null && mimeFilter.startsWith("image/") && isVideoFile(targetFile)) {
                                            val bmp = decodeMediaThumbnail(targetFile, null, pkg)
                                            if (bmp != null) {
                                                val pipe = ParcelFileDescriptor.createPipe()
                                                copyExecutor.execute {
                                                    try {
                                                        ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                                                            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                                                        }
                                                    } catch (_: Throwable) {}
                                                }
                                                param.result = AssetFileDescriptor(pipe[0], 0, AssetFileDescriptor.UNKNOWN_LENGTH)
                                                return
                                            }
                                        }
                                        val pfd = ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
                                        param.result = AssetFileDescriptor(pfd, 0, targetFile.length())
                                    }
                                    else -> {
                                        val pfd = ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
                                        param.result = AssetFileDescriptor(pfd, 0, targetFile.length())
                                    }
                                }
                                return
                            } catch (_: Throwable) {}
                        }
                        val rel = relativeToSandbox(sandboxRoot, targetFile)
                        val pfd = openProviderPfd(pkg, rel, "r")
                        if (pfd != null) {
                            val statLen = try { pfd.statSize.takeIf { it > 0L } } catch (_: Throwable) { null }
                                ?: AssetFileDescriptor.UNKNOWN_LENGTH
                            when (methodName) {
                                "openInputStream" -> param.result = ParcelFileDescriptor.AutoCloseInputStream(pfd)
                                "loadThumbnail" -> {
                                    try { pfd.close() } catch (_: Throwable) {}
                                    val sizeArg = param.args.firstOrNull { it is android.util.Size } as? android.util.Size
                                    decodeMediaThumbnail(targetFile, sizeArg, pkg)?.let { bmp ->
                                        param.result = bmp
                                    }
                                }
                                "openTypedAssetFileDescriptor" -> {
                                    val mimeFilter = param.args.getOrNull(1) as? String
                                    if (mimeFilter != null && mimeFilter.startsWith("image/") && isVideoFile(targetFile)) {
                                        try { pfd.close() } catch (_: Throwable) {}
                                        val bmp = decodeMediaThumbnail(targetFile, null, pkg)
                                        if (bmp != null) {
                                            val pipe = ParcelFileDescriptor.createPipe()
                                            copyExecutor.execute {
                                                try {
                                                    ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                                                        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                                                    }
                                                } catch (_: Throwable) {}
                                            }
                                            param.result = AssetFileDescriptor(pipe[0], 0, AssetFileDescriptor.UNKNOWN_LENGTH)
                                            return
                                        }
                                        val reopen = openProviderPfd(pkg, rel, "r")
                                        if (reopen != null) {
                                            param.result = AssetFileDescriptor(reopen, 0, statLen)
                                            return
                                        }
                                    } else {
                                        param.result = AssetFileDescriptor(pfd, 0, statLen)
                                    }
                                }
                                "openFileDescriptor", "openFile" -> param.result = pfd
                                else -> param.result = AssetFileDescriptor(pfd, 0, statLen)
                            }
                            return
                        }
                    }

                    // User explicitly picked this URI via a picker/gallery: Allow it!
                    if (userAllowedUris.containsKey(uriStr)) {
                        XposedBridge.log("[IsoVault] Allowed user-picked URI read in $pkg: $uriStr")
                        return
                    }

                    // URI does NOT belong to the sandbox: Block read access to protect phone's real gallery
                    param.throwable = FileNotFoundException("Protected by IsoVault: media URI isolated")
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }

        val resolverOpenMethods = listOf(
            "openInputStream",
            "openOutputStream",
            "openFileDescriptor",
            "openAssetFileDescriptor",
            "openTypedAssetFileDescriptor",
            "loadThumbnail"
        )
        for (m in resolverOpenMethods) {
            try { XposedBridge.hookAllMethods(ContentResolver::class.java, m, mediaStreamAndDescriptorHook) } catch (_: Throwable) {}
        }

        val clientOpenMethods = listOf("openFile", "openAssetFile", "openTypedAssetFile")
        for (m in clientOpenMethods) {
            try { XposedBridge.hookAllMethods(ContentProviderClient::class.java, m, mediaStreamAndDescriptorHook) } catch (_: Throwable) {}
        }

        val mediaStoreThumbHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val origId = (param.args.getOrNull(1) as? Number)?.toLong() ?: return
                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated) return
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val targetFile = virtualMediaMap[origId] ?: run {
                        val scanned = collectAllSandboxMedia(sandboxRoot, pkg, "all")
                        scanned.firstOrNull { registerSandboxMedia(it.file) == origId }?.file
                    }
                    if (targetFile != null) {
                        decodeMediaThumbnail(targetFile, null, pkg)?.let { bmp ->
                            param.result = bmp
                        }
                    }
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }
        try {
            XposedBridge.hookAllMethods(MediaStore.Video.Thumbnails::class.java, "getThumbnail", mediaStoreThumbHook)
            XposedBridge.hookAllMethods(MediaStore.Images.Thumbnails::class.java, "getThumbnail", mediaStoreThumbHook)
        } catch (_: Throwable) {}

        val rewriteToSandboxFile = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val i = param.args.indexOfFirst { it is Uri }
                if (i >= 0) {
                    val uri = param.args[i] as Uri
                    val uriStr = uri.toString()
                    if (userAllowedUris.containsKey(uriStr) || userAllowedUris.containsKey(uriStr.substringBefore('?'))) return
                    isHandlingHook.set(true)
                    try {
                        val sandboxRoot = getOrCreateSandboxRoot(pkg)
                        val file = resolveSandboxFileForUri(uri, sandboxRoot, pkg)
                        if (file != null) {
                            param.args[i] = if (file.exists() && file.canRead()) {
                                Uri.fromFile(file)
                            } else {
                                val rel = relativeToSandbox(sandboxRoot, file)
                                IsoVaultConfigProvider.buildSandboxFileUri(pkg, rel)
                            }
                        }
                    } finally {
                        isHandlingHook.set(false)
                    }
                    return
                }
                val pathArg = param.args.firstOrNull() as? String
                if (pathArg != null && param.thisObject is MediaMetadataRetriever && isSandboxOrInterceptedPath(pkg, pathArg)) {
                    isHandlingHook.set(true)
                    try {
                        val rule = resolveRuleForPackage(pkg)
                        if (!rule.isIsolated || isWhitelisted(pathArg, rule.whitelistedFolders)) return
                        val sandboxRoot = getOrCreateSandboxRoot(pkg)
                        val targetFile = resolveSandboxTargetForPath(sandboxRoot, pathArg)
                        param.args[0] = targetFile.absolutePath
                        if (!targetFile.exists() || !targetFile.canRead()) {
                            val rel = relativeToSandbox(sandboxRoot, targetFile)
                            openProviderPfd(pkg, rel, "r")?.use { pfd ->
                                (param.thisObject as MediaMetadataRetriever).setDataSource(pfd.fileDescriptor)
                                param.result = null
                            }
                        }
                    } catch (_: Throwable) {
                    } finally {
                        isHandlingHook.set(false)
                    }
                }
            }
        }
        try {
            XposedBridge.hookAllMethods(ImageDecoder::class.java, "createSource", rewriteToSandboxFile)
            XposedBridge.hookAllMethods(MediaMetadataRetriever::class.java, "setDataSource", rewriteToSandboxFile)
        } catch (_: Throwable) {}

        // D. Delete and Update (Crucial for Android 10+ IS_PENDING=0 media commit in Snapchat & WhatsApp)
        val mediaUpdateHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val uri = param.args.firstOrNull { it is Uri } as? Uri ?: return
                val rule = resolveRuleForPackage(pkg)
                if (rule.isIsolated && rule.mode == IsolationMode.READ_ONLY) {
                    param.result = 0
                    return
                }
                val sandboxRoot = getOrCreateSandboxRoot(pkg)
                val targetFile = resolveSandboxFileForUri(uri, sandboxRoot, pkg)
                if (targetFile != null) {
                    val values = param.args.firstOrNull { it is ContentValues } as? ContentValues
                    val rawNewName = values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
                        ?: values?.getAsString("_display_name")
                    if (!rawNewName.isNullOrBlank()) {
                        val safeNewName = IsolationRuleManager.sanitizeFileName(rawNewName, targetFile.name)
                            .removePrefix(".")
                            .ifEmpty { targetFile.name }
                        if (safeNewName != targetFile.name) {
                            val parentDir = targetFile.parentFile ?: sandboxRoot
                            val renamed = File(parentDir, safeNewName)
                            if (IsolationRuleManager.isPathInsideRoot(sandboxRoot, renamed)) {
                                var ok = try { targetFile.renameTo(renamed) } catch (_: Throwable) { false }
                                if (!ok) {
                                    val fromRel = relativeToSandbox(sandboxRoot, targetFile)
                                    val toRel = relativeToSandbox(sandboxRoot, renamed)
                                    ok = callProvider(
                                        IsoVaultConfigProvider.METHOD_RENAME_SANDBOX,
                                        pkg,
                                        Bundle().apply {
                                            putString("fromRel", fromRel)
                                            putString("toRel", toRel)
                                        }
                                    )?.getBoolean("ok", false) == true
                                }
                                if (ok) {
                                    registerSandboxMedia(renamed)
                                    virtualUriMap[uri.toString()] = renamed
                                }
                            }
                        }
                    }
                    param.result = 1
                } else if (isMediaOrExternalDocumentUri(uri)) {
                    if (rule.isIsolated && !isGalleryWhitelisted(rule)) {
                        param.result = 1
                    }
                }
            }
        }

        val mediaDeleteHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val uri = param.args.firstOrNull { it is Uri } as? Uri ?: return
                val rule = resolveRuleForPackage(pkg)
                if (rule.isIsolated && rule.mode == IsolationMode.READ_ONLY) {
                    param.result = 0
                    return
                }
                val sandboxRoot = getOrCreateSandboxRoot(pkg)
                val targetFile = resolveSandboxFileForUri(uri, sandboxRoot, pkg)
                if (targetFile != null) {
                    var deleted = try { targetFile.delete() } catch (_: Throwable) { false }
                    if (!deleted && targetFile.exists()) {
                        val rel = relativeToSandbox(sandboxRoot, targetFile)
                        callProvider(
                            IsoVaultConfigProvider.METHOD_DELETE_SANDBOX,
                            pkg,
                            Bundle().apply { putString("rel", rel) }
                        )
                    }
                    virtualUriMap.remove(uri.toString())
                    param.result = 1
                } else if (isMediaOrExternalDocumentUri(uri)) {
                    if (rule.isIsolated && !isGalleryWhitelisted(rule)) {
                        param.result = 1
                    }
                }
            }
        }
        try {
            XposedBridge.hookAllMethods(ContentResolver::class.java, "update", mediaUpdateHook)
            XposedBridge.hookAllMethods(ContentProviderClient::class.java, "update", mediaUpdateHook)
            XposedBridge.hookAllMethods(ContentResolver::class.java, "delete", mediaDeleteHook)
            XposedBridge.hookAllMethods(ContentProviderClient::class.java, "delete", mediaDeleteHook)
        } catch (_: Throwable) {}

        // E. Intercept MediaScannerConnection.scanFile & ACTION_MEDIA_SCANNER_SCAN_FILE
        // Prevents WhatsApp/apps from telling the system MediaProvider to scan files inside .HollowMount
        // (which would otherwise leak captured photos into the phone's real Gallery despite .nomedia).
        try {
            val scannerClass = android.media.MediaScannerConnection::class.java
            XposedBridge.hookAllMethods(
                scannerClass,
                "scanFile",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        isHandlingHook.set(true)
                        try {
                            val rule = resolveRuleForPackage(pkg)
                            if (!rule.isIsolated) return
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)

                            // Static scanFile(Context, String[] paths, String[] mimeTypes, OnScanCompletedListener)
                            val pathsArg = param.args.getOrNull(1) as? Array<*>
                            if (pathsArg != null) {
                                val callback = param.args.getOrNull(3) as? android.media.MediaScannerConnection.OnScanCompletedListener
                                param.result = null // Never call real system MediaProvider
                                for (raw in pathsArg) {
                                    val pathStr = raw as? String ?: continue
                                    val targetFile = try {
                                        resolveSandboxTargetForPath(sandboxRoot, pathStr)
                                    } catch (_: Throwable) { null }
                                    val resultUri: Uri? = if (targetFile != null &&
                                        rule.mode != IsolationMode.READ_ONLY &&
                                        IsolationRuleManager.shouldIncludeMediaFile(targetFile, sandboxRoot)
                                    ) {
                                        val id = registerSandboxMedia(targetFile)
                                        val ext = targetFile.extension.lowercase()
                                        val mime = getMimeTypeFromExtension(ext)
                                        val uStr = when {
                                            mime.startsWith("video/") -> "content://media/external/video/media/$id"
                                            mime.startsWith("audio/") -> "content://media/external/audio/media/$id"
                                            else -> "content://media/external/images/media/$id"
                                        }
                                        Uri.parse(uStr).also { virtualUriMap[uStr] = targetFile }
                                    } else {
                                        null
                                    }
                                    if (callback != null) {
                                        Handler(Looper.getMainLooper()).post {
                                            try { callback.onScanCompleted(pathStr, resultUri) } catch (_: Throwable) {}
                                        }
                                    }
                                }
                                return
                            }

                            // Instance scanFile(String path, String mimeType)
                            val singlePath = param.args.getOrNull(0) as? String
                            if (singlePath != null) {
                                param.result = null // Never call real system MediaProvider
                                val targetFile = try {
                                    resolveSandboxTargetForPath(sandboxRoot, singlePath)
                                } catch (_: Throwable) { null }
                                if (targetFile != null &&
                                    rule.mode != IsolationMode.READ_ONLY &&
                                    IsolationRuleManager.shouldIncludeMediaFile(targetFile, sandboxRoot)
                                ) {
                                    registerSandboxMedia(targetFile)
                                }
                            }
                        } finally {
                            isHandlingHook.set(false)
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        val mediaBroadcastHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val intent = param.args.firstOrNull { it is Intent } as? Intent ?: return
                val action = intent.action ?: return
                @Suppress("DEPRECATION")
                if (action != Intent.ACTION_MEDIA_SCANNER_SCAN_FILE && action != Intent.ACTION_MEDIA_MOUNTED) return
                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated) return
                    param.result = null // Swallow broadcast so system MediaProvider never indexes sandbox files
                    val path = intent.data?.path ?: return
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val targetFile = try {
                        resolveSandboxTargetForPath(sandboxRoot, path)
                    } catch (_: Throwable) { null }
                    if (targetFile != null &&
                        rule.mode != IsolationMode.READ_ONLY &&
                        IsolationRuleManager.shouldIncludeMediaFile(targetFile, sandboxRoot)
                    ) {
                        registerSandboxMedia(targetFile)
                    }
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }
        for (clsName in listOf("android.content.ContextWrapper", "android.app.ContextImpl")) {
            try {
                val cls = XposedHelpers.findClass(clsName, lpparam.classLoader)
                for (m in listOf("sendBroadcast", "sendBroadcastAsUser", "sendOrderedBroadcast")) {
                    try { XposedBridge.hookAllMethods(cls, m, mediaBroadcastHook) } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {}
        }

        // F. Intercept Android 10–16 MediaStore.scanFile / scanVolume via ContentResolver.call("scan_file" / "scan_volume")
        // Prevents ModernMediaScanner inside com.google.android.providers.media.module from receiving
        // any /data/local/<folderName> path over Binder IPC.
        val mediaScanCallHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val methodArg = param.args.firstOrNull {
                    it == "scan_file" || it == "scan_volume"
                } as? String ?: return

                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated) return
                    val out = Bundle()
                    if (methodArg == "scan_file") {
                        // In ContentResolver.call(authority/uri, method, arg, extras), arg is right after method
                        val methodIdx = param.args.indexOfFirst { it == "scan_file" }
                        val pathArg = param.args.getOrNull(methodIdx + 1) as? String
                        if (!pathArg.isNullOrBlank()) {
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val targetFile = try {
                                resolveSandboxTargetForPath(sandboxRoot, pathArg)
                            } catch (_: Throwable) { null }
                            if (targetFile != null &&
                                rule.mode != IsolationMode.READ_ONLY &&
                                IsolationRuleManager.shouldIncludeMediaFile(targetFile, sandboxRoot)
                            ) {
                                val id = registerSandboxMedia(targetFile)
                                val ext = targetFile.extension.lowercase()
                                val mime = getMimeTypeFromExtension(ext)
                                val uStr = when {
                                    mime.startsWith("video/") -> "content://media/external/video/media/$id"
                                    mime.startsWith("audio/") -> "content://media/external/audio/media/$id"
                                    else -> "content://media/external/images/media/$id"
                                }
                                val uri = Uri.parse(uStr).also { virtualUriMap[uStr] = targetFile }
                                out.putParcelable("value", uri)
                            }
                        }
                    }
                    param.result = out
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }
        try {
            XposedBridge.hookAllMethods(ContentResolver::class.java, "call", mediaScanCallHook)
            XposedBridge.hookAllMethods(ContentProviderClient::class.java, "call", mediaScanCallHook)
        } catch (_: Throwable) {}
    }

    /**
     * LAYER 2: Local Gallery SQLiteSession CursorWindow Guard.
     * Only blocks raw SQL queries that explicitly reference un-redirected real phone DCIM/Pictures paths.
     * Does NOT wipe Snapchat's `camera_roll` deduplication table (wiping `camera_roll` caused Snapchat
     * to re-insert the same sandbox MediaStore items 4x -> 8x on every Camera Roll open).
     */
    private fun attachSnapchatAndGallerySqliteHooks(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String
    ) {
        try {
            val sqliteSessionClass = XposedHelpers.findClass("android.database.sqlite.SQLiteSession", null)
            XposedBridge.hookAllMethods(
                sqliteSessionClass,
                "executeForCursorWindow",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        val sql = param.args.firstOrNull() as? String ?: return
                        val lower = sql.trimStart().lowercase()
                        if (!lower.startsWith("select")) return

                        if ((lower.contains("/storage/emulated/0/dcim") && !lower.contains("hollowmount")) ||
                            (lower.contains("/storage/emulated/0/pictures") && !lower.contains("hollowmount"))
                        ) {
                            isHandlingHook.set(true)
                            try {
                                val rule = resolveRuleForPackage(pkg)
                                if (!rule.isIsolated || rule.mode == IsolationMode.READ_ONLY) return
                                if (isGalleryWhitelisted(rule)) return

                                val window = param.args.firstOrNull { it is CursorWindow } as? CursorWindow
                                window?.clear()
                                param.result = 0
                            } finally {
                                isHandlingHook.set(false)
                            }
                        }
                    }
                }
            )
        } catch (_: Throwable) {}
    }

    /**
     * LAYER 3: System picker handling.
     * The system pickers still open normally (they are not replaced); Whatever the user explicitly
     * picks is recorded in [userAllowedUris] so the app may read it, and a copy is stored in the
     * private sandbox.
     */
    private fun attachPickerInterceptorHooks(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String
    ) {
        try {
            XposedBridge.hookAllMethods(
                Activity::class.java,
                "startActivityForResult",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        val intent = param.args.firstOrNull { it is Intent } as? Intent ?: return
                        if (!isExternalPickerIntent(intent, pkg)) return

                        isHandlingHook.set(true)
                        try {
                            val rule = resolveRuleForPackage(pkg)
                            if (!rule.isIsolated || rule.mode == IsolationMode.READ_ONLY) return
                            if (isGalleryWhitelisted(rule)) return

                            if (rule.pickerPolicy == PickerPolicy.BLOCK) {
                                val activity = param.thisObject as? Activity
                                val requestCode = param.args.getOrNull(1) as? Int
                                if (activity != null && requestCode != null && requestCode >= 0) {
                                    param.result = null // the picker never opens
                                    cancelPicker(activity, requestCode)
                                    XposedBridge.log("[IsoVault] Blocked system picker in $pkg")
                                    return
                                }
                            }
                        } finally {
                            isHandlingHook.set(false)
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        // Track user-selected URIs in dispatchActivityResult so every result passes through it, including Activity Result API
        try {
            XposedBridge.hookAllMethods(Activity::class.java, "dispatchActivityResult", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    // signature: (String who, int requestCode, int resultCode, Intent data, String reason)
                    val resultCode = param.args.getOrNull(2) as? Int ?: return
                    val data = param.args.getOrNull(3) as? Intent
                    handlePickResult(param.thisObject as? Activity, pkg, resultCode, data)
                }
            })
        } catch (_: Throwable) {}
    }

    private fun handlePickResult(activity: Activity?, pkg: String, resultCode: Int, data: Intent?) {
        if (resultCode != Activity.RESULT_OK || data == null) return
        val picked = mutableListOf<Uri>()
        data.data?.let { picked.add(it) }
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { picked.add(it) }
        }
        for (u in picked) {
            val key = u.toString()
            userAllowedUris[key] = true
            userAllowedUris[key.substringBefore('?')] = true
            if (activity == null) continue
            copyExecutor.execute {
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (rule.mode == IsolationMode.READ_ONLY) return@execute
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val resolver = activity.contentResolver
                    val mime = try { resolver.getType(u) } catch (_: Throwable) { null }
                    val queriedName = try {
                        resolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }
                    } catch (_: Throwable) { null }
                    val extFromMime = mime?.let {
                        android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it)
                    }
                    val fallbackExt = extFromMime ?: guessExtension(u)
                    val rawBase = queriedName?.substringAfterLast('/')?.substringAfterLast(':')?.trim()
                    val safeFileName = if (!rawBase.isNullOrBlank()) {
                        val cleaned = IsolationRuleManager.sanitizeFileName(rawBase, "picked_${System.nanoTime()}.$fallbackExt")
                        if (cleaned.contains('.')) cleaned else "$cleaned.$fallbackExt"
                    } else {
                        "picked_${System.nanoTime()}.$fallbackExt"
                    }
                    val folder = when {
                        mime?.startsWith("video/") == true || fallbackExt in setOf("mp4", "mkv", "mov", "3gp", "webm") -> "Movies"
                        mime?.startsWith("audio/") == true || fallbackExt in setOf("mp3", "m4a", "wav", "ogg", "opus", "aac", "flac") -> "Music"
                        mime?.startsWith("image/") == true || fallbackExt in setOf("jpg", "jpeg", "png", "webp", "gif", "heic") -> "Pictures"
                        else -> "Download"
                    }
                    val relDst = "$folder/$safeFileName"
                    val dst = File(sandboxRoot, relDst)
                    var copiedDirect = false
                    try {
                        dst.parentFile?.let { IsolationRuleManager.mkdirsInVault(it, sandboxRoot) }
                        resolver.openInputStream(u)?.use { i ->
                            FileOutputStream(dst).use { o -> i.copyTo(o) }
                        }
                        copiedDirect = dst.exists() && dst.length() > 0L
                        if (copiedDirect) {
                            IsolationRuleManager.makeWorldAccessibleInVault(dst, sandboxRoot)
                        }
                    } catch (_: Throwable) {}
                    if (!copiedDirect) {
                        val pfd = openProviderPfd(pkg, relDst, "rwt") ?: openProviderPfd(pkg, relDst, "w")
                        if (pfd != null) {
                            resolver.openInputStream(u)?.use { i ->
                                ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { o -> i.copyTo(o) }
                            }
                        }
                    }
                    if (dst.exists() && dst.length() > 0L) {
                        registerSandboxMedia(dst)
                    }
                } catch (_: Throwable) {}
            }
        }
    }

    private fun isExternalPickerIntent(intent: Intent?, pkg: String): Boolean {
        if (intent == null) return false

        // NEVER intercept in-app activities within the target app itself (e.g. WhatsApp gallery, Snapchat camera roll)
        val componentPkg = intent.component?.packageName
        val targetPkg = intent.`package`
        if (componentPkg == pkg || targetPkg == pkg) {
            return false
        }

        val action = intent.action ?: ""
        if (action == Intent.ACTION_CHOOSER) {
            @Suppress("DEPRECATION")
            val target = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (isExternalPickerIntent(target, pkg)) return true
        }

        val pickerActions = setOf(
            Intent.ACTION_PICK,
            Intent.ACTION_GET_CONTENT,
            Intent.ACTION_OPEN_DOCUMENT,
            Intent.ACTION_OPEN_DOCUMENT_TREE,
            "android.provider.action.PICK_IMAGES",
            "com.google.android.gms.provider.action.PICK_IMAGES",
            "androidx.activity.result.contract.action.PICK_IMAGES"
        )
        if (action in pickerActions) return true

        val type = intent.type?.lowercase() ?: ""
        if ((action.contains("PICK", ignoreCase = true) || action.contains("CONTENT", ignoreCase = true)) &&
            (type.startsWith("image/") || type.startsWith("video/") || type.startsWith("audio/") || type == "*/*")
        ) {
            return true
        }

        val targetPkgLower = (targetPkg ?: componentPkg ?: "").lowercase()
        if (targetPkgLower.contains("photopicker") ||
            targetPkgLower.contains("documentsui") ||
            targetPkgLower.contains("providers.media")
        ) {
            return true
        }

        val dataUri = intent.data
        if (dataUri != null && isMediaOrExternalDocumentUri(dataUri)) {
            return true
        }

        return false
    }

    private fun isSandboxOrInterceptedPath(pkg: String, path: String): Boolean {
        val norm = path.replace("\\", "/")
        if (IsolationRuleManager.isVaultPath(norm)) {
            return !isVolumeMounted()
        }
        return shouldInterceptPath(pkg, path)
    }

    private fun resolveSandboxTargetForPath(sandboxRoot: File, path: String): File {
        val norm = path.replace("\\", "/")
        val rootNorm = sandboxRoot.absolutePath.replace("\\", "/").trimEnd('/')
        if (norm == rootNorm) return sandboxRoot
        if (norm.startsWith("$rootNorm/")) {
            val rel = IsolationRuleManager.sanitizeRelative(norm.removePrefix("$rootNorm/"))
            return IsolationRuleManager.resolveSafeChild(sandboxRoot, rel)
        }
        val rel = IsolationRuleManager.extractRelative(norm)
        return IsolationRuleManager.resolveSafeChild(sandboxRoot, rel)
    }

    private fun listMergedSandboxNames(sandboxDir: File, pkg: String, relative: String): List<String> {
        val merged = LinkedHashSet<String>()
        sandboxDir.list()?.forEach { merged.add(it) }
        val providerNames = callProvider(
            IsoVaultConfigProvider.METHOD_LIST_SANDBOX,
            pkg,
            Bundle().apply { putString("rel", relative) }
        )?.getStringArray("names")
        providerNames?.forEach { merged.add(it) }
        return merged.filter { it != ".nomedia" && it != ".workspace_seeded_v1" }
    }

    /**
     * LAYER 4: Java File Redirection & Virtual Directory Listing.
     * Redirects `/storage/emulated/0/<rel>` paths to the active sandbox root and seamlessly falls
     * back to IsoVaultConfigProvider whenever Scoped Storage FUSE restricts cross-UID operations.
     */
    private fun attachFileHooks(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String,
        initialRule: IsolationRuleManager.AppRule
    ) {
        // 1. File(String pathname)
        try {
            XposedHelpers.findAndHookConstructor(
                File::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        val path = param.args[0] as? String ?: return
                        if (shouldInterceptPath(pkg, path)) {
                            isHandlingHook.set(true)
                            try {
                                val redirected = redirectPathForApp(pkg, path, initialRule)
                                if (redirected != path) {
                                    param.args[0] = redirected
                                }
                            } finally {
                                isHandlingHook.set(false)
                            }
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        // 2. File(String parent, String child)
        try {
            XposedHelpers.findAndHookConstructor(
                File::class.java,
                String::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        val parent = param.args[0] as? String ?: return
                        val child = param.args[1] as? String ?: return
                        val full = "${parent.trimEnd('/')}/${child.trimStart('/')}"
                        if (shouldInterceptPath(pkg, full)) {
                            isHandlingHook.set(true)
                            try {
                                val redirected = redirectPathForApp(pkg, full, initialRule)
                                if (redirected != full) {
                                    param.args[0] = redirected.substringBeforeLast('/').ifEmpty { "/" }
                                    param.args[1] = redirected.substringAfterLast('/')
                                }
                            } finally {
                                isHandlingHook.set(false)
                            }
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        // 3. File(File parent, String child)
        try {
            XposedHelpers.findAndHookConstructor(
                File::class.java,
                File::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        val parentFile = param.args[0] as? File ?: return
                        val child = param.args[1] as? String ?: return
                        isHandlingHook.set(true)
                        try {
                            val full = "${parentFile.path.trimEnd('/')}/${child.trimStart('/')}"
                            if (shouldInterceptPath(pkg, full)) {
                                val redirected = redirectPathForApp(pkg, full, initialRule)
                                if (redirected != full) {
                                    param.args[0] = File(redirected.substringBeforeLast('/').ifEmpty { "/" })
                                    param.args[1] = redirected.substringAfterLast('/')
                                }
                            }
                        } finally {
                            isHandlingHook.set(false)
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        // 4. File.list() & File.list(FilenameFilter) -> merged directory listing hiding .nomedia markers
        val listStringsHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val file = param.thisObject as? File ?: return
                val path = file.path
                if (isSandboxOrInterceptedPath(pkg, path)) {
                    isHandlingHook.set(true)
                    try {
                        val rule = resolveRuleForPackage(pkg)
                        if (rule.isIsolated && !isWhitelisted(path, rule.whitelistedFolders)) {
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val sandboxDir = try {
                                resolveSandboxTargetForPath(sandboxRoot, path)
                            } catch (_: Throwable) {
                                sandboxRoot
                            }
                            val relative = relativeToSandbox(sandboxRoot, sandboxDir)
                            if (rule.mode == IsolationMode.FAKE_EMPTY && isMediaRelativeFolder(relative)) {
                                param.result = emptyArray<String>()
                                return
                            }
                            if (!sandboxDir.exists() && relative.isEmpty()) {
                                sandboxDir.mkdirs()
                            }
                            val rawNames = listMergedSandboxNames(sandboxDir, pkg, relative).toTypedArray()
                            val filter = param.args.firstOrNull() as? FilenameFilter
                            param.result = if (filter != null) {
                                rawNames.filter { filter.accept(sandboxDir, it) }.toTypedArray()
                            } else {
                                rawNames
                            }
                        }
                    } catch (_: Throwable) {
                    } finally {
                        isHandlingHook.set(false)
                    }
                }
            }
        }

        // 5. File.listFiles() -> merged directory listing hiding .nomedia markers
        val listFilesHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val file = param.thisObject as? File ?: return
                val path = file.path
                if (isSandboxOrInterceptedPath(pkg, path)) {
                    isHandlingHook.set(true)
                    try {
                        val rule = resolveRuleForPackage(pkg)
                        if (rule.isIsolated && !isWhitelisted(path, rule.whitelistedFolders)) {
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val sandboxDir = try {
                                resolveSandboxTargetForPath(sandboxRoot, path)
                            } catch (_: Throwable) {
                                sandboxRoot
                            }
                            val relative = relativeToSandbox(sandboxRoot, sandboxDir)
                            if (rule.mode == IsolationMode.FAKE_EMPTY && isMediaRelativeFolder(relative)) {
                                param.result = emptyArray<File>()
                                return
                            }
                            if (!sandboxDir.exists() && relative.isEmpty()) {
                                sandboxDir.mkdirs()
                            }
                            val rawNames = listMergedSandboxNames(sandboxDir, pkg, relative)
                            val files = rawNames.map { File(sandboxDir, it) }.toTypedArray()
                            val fnFilter = param.args.firstOrNull() as? FilenameFilter
                            val fFilter = param.args.firstOrNull() as? FileFilter
                            param.result = when {
                                fnFilter != null -> files.filter { fnFilter.accept(sandboxDir, it.name) }.toTypedArray()
                                fFilter != null -> files.filter { fFilter.accept(it) }.toTypedArray()
                                else -> files
                            }
                        }
                    } catch (_: Throwable) {
                    } finally {
                        isHandlingHook.set(false)
                    }
                }
            }
        }

        try {
            XposedHelpers.findAndHookMethod(File::class.java, "list", listStringsHook)
            XposedHelpers.findAndHookMethod(File::class.java, "list", FilenameFilter::class.java, listStringsHook)
            XposedHelpers.findAndHookMethod(File::class.java, "listFiles", listFilesHook)
            XposedHelpers.findAndHookMethod(File::class.java, "listFiles", FilenameFilter::class.java, listFilesHook)
            XposedHelpers.findAndHookMethod(File::class.java, "listFiles", FileFilter::class.java, listFilesHook)
        } catch (_: Throwable) {}

        // 6. View Only (READ_ONLY) write-block hooks + on-demand parent directory creation + Provider IPC fallback
        val readOnlyWriteGuardHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val file = param.thisObject as? File ?: return
                val path = file.path
                val methodName = param.method.name
                if (methodName == "renameTo") {
                    val dest = param.args.firstOrNull() as? File ?: return
                    val destPath = dest.path
                    if (isSandboxOrInterceptedPath(pkg, path) || isSandboxOrInterceptedPath(pkg, destPath)) {
                        val rule = resolveRuleForPackage(pkg)
                        if (rule.isIsolated && rule.mode == IsolationMode.READ_ONLY) {
                            param.result = false
                            return
                        }
                        isHandlingHook.set(true)
                        try {
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            dest.parentFile?.let { IsolationRuleManager.mkdirsInVault(it, sandboxRoot) }
                        } catch (_: Throwable) {
                        } finally {
                            isHandlingHook.set(false)
                        }
                    }
                    // If moving from the app's own private /data/user or /data/data into the vault, copy + delete
                    if ((path.startsWith("/data/user/") || path.startsWith("/data/data/")) &&
                        !IsolationRuleManager.isVaultPath(path) &&
                        IsolationRuleManager.isVaultPath(destPath)
                    ) {
                        isHandlingHook.set(true)
                        try {
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val destTarget = resolveSandboxTargetForPath(sandboxRoot, destPath)
                            var copied = false
                            try {
                                destTarget.parentFile?.let { IsolationRuleManager.mkdirsInVault(it, sandboxRoot) }
                                file.inputStream().use { inp ->
                                    destTarget.outputStream().use { out -> inp.copyTo(out) }
                                }
                                IsolationRuleManager.makeWorldAccessibleInVault(destTarget, sandboxRoot)
                                copied = true
                            } catch (_: Throwable) {
                                val toRel = relativeToSandbox(sandboxRoot, destTarget)
                                openProviderPfd(pkg, toRel, "rwt")?.use { pfd ->
                                    file.inputStream().use { inp ->
                                        ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { out -> inp.copyTo(out) }
                                    }
                                    copied = true
                                }
                            }
                            if (copied) {
                                file.delete()
                                param.result = true
                            }
                        } catch (_: Throwable) {
                        } finally {
                            isHandlingHook.set(false)
                        }
                        return
                    }
                }
                if (isSandboxOrInterceptedPath(pkg, path)) {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated || isWhitelisted(path, rule.whitelistedFolders)) return
                    if (rule.mode == IsolationMode.READ_ONLY) {
                        param.result = false
                        return
                    }
                    if (methodName == "mkdir" || methodName == "mkdirs") {
                        isHandlingHook.set(true)
                        try {
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val target = resolveSandboxTargetForPath(sandboxRoot, path)
                            if (target.exists()) {
                                param.result = false
                                return
                            }
                            if (IsolationRuleManager.mkdirsInVault(target, sandboxRoot)) {
                                IsolationRuleManager.makeWorldAccessibleInVault(target, sandboxRoot)
                                param.result = true
                                return
                            }
                            val rel = relativeToSandbox(sandboxRoot, target)
                            val ok = callProvider(
                                IsoVaultConfigProvider.METHOD_MKDIR_SANDBOX,
                                pkg,
                                Bundle().apply { putString("rel", rel) }
                            )?.getBoolean("ok", false) == true
                            param.result = ok
                        } catch (_: Throwable) {
                        } finally {
                            isHandlingHook.set(false)
                        }
                        return
                    }
                    // Auto-create missing parent folders when an enabled app calls createNewFile()
                    if (methodName == "createNewFile") {
                        isHandlingHook.set(true)
                        try {
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val target = resolveSandboxTargetForPath(sandboxRoot, path)
                            target.parentFile?.let {
                                IsolationRuleManager.mkdirsInVault(it, sandboxRoot)
                                IsolationRuleManager.makeWorldAccessibleInVault(it, sandboxRoot)
                            }
                        } catch (_: Throwable) {
                        } finally {
                            isHandlingHook.set(false)
                        }
                    }
                }
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val file = param.thisObject as? File ?: return
                val path = file.path
                val methodName = param.method.name

                if (!isSandboxOrInterceptedPath(pkg, path) &&
                    !(methodName == "renameTo" && (param.args.firstOrNull() as? File)?.let { isSandboxOrInterceptedPath(pkg, it.path) } == true)
                ) {
                    return
                }

                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated || rule.mode == IsolationMode.READ_ONLY || isWhitelisted(path, rule.whitelistedFolders)) return
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val target = resolveSandboxTargetForPath(sandboxRoot, path)
                    val rel = relativeToSandbox(sandboxRoot, target)

                    if (param.result == true) {
                        val mutated = if (methodName == "renameTo") (param.args.firstOrNull() as? File) ?: target else target
                        IsolationRuleManager.makeWorldAccessibleInVault(mutated, sandboxRoot)
                        return
                    }

                    // Fallback to IsoVaultConfigProvider when direct File mutation or canWrite fails under Scoped Storage
                    when (methodName) {
                        "canWrite" -> {
                            param.result = true
                        }
                        "mkdir", "mkdirs" -> {
                            val ok = callProvider(
                                IsoVaultConfigProvider.METHOD_MKDIR_SANDBOX,
                                pkg,
                                Bundle().apply { putString("rel", rel) }
                            )?.getBoolean("ok", false) == true
                            if (ok) param.result = true
                        }
                        "createNewFile" -> {
                            val ok = callProvider(
                                IsoVaultConfigProvider.METHOD_CREATE_SANDBOX_FILE,
                                pkg,
                                Bundle().apply { putString("rel", rel) }
                            )?.getBoolean("ok", false) == true
                            if (ok) {
                                param.throwable = null
                                param.result = true
                            }
                        }
                        "delete" -> {
                            val ok = callProvider(
                                IsoVaultConfigProvider.METHOD_DELETE_SANDBOX,
                                pkg,
                                Bundle().apply { putString("rel", rel) }
                            )?.getBoolean("ok", false) == true
                            if (ok) param.result = true
                        }
                        "renameTo" -> {
                            val dest = param.args.firstOrNull() as? File ?: return
                            val destTarget = resolveSandboxTargetForPath(sandboxRoot, dest.path)
                            val toRel = relativeToSandbox(sandboxRoot, destTarget)
                            val ok = callProvider(
                                IsoVaultConfigProvider.METHOD_RENAME_SANDBOX,
                                pkg,
                                Bundle().apply {
                                    putString("fromRel", rel)
                                    putString("toRel", toRel)
                                }
                            )?.getBoolean("ok", false) == true
                            if (ok) param.result = true
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }
        try {
            for (m in listOf("canWrite", "createNewFile", "mkdir", "mkdirs", "delete")) {
                XposedHelpers.findAndHookMethod(File::class.java, m, readOnlyWriteGuardHook)
            }
            XposedHelpers.findAndHookMethod(
                File::class.java,
                "renameTo",
                File::class.java,
                readOnlyWriteGuardHook
            )
        } catch (_: Throwable) {}

        // 6B. File status hooks (exists, isDirectory, isFile, canRead, length, lastModified) fallback to IsoVaultConfigProvider
        val fileStatFallbackHook = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val file = param.thisObject as? File ?: return
                val path = file.path
                if (!isSandboxOrInterceptedPath(pkg, path)) return
                val methodName = param.method.name
                val needsFallback = when (methodName) {
                    "length", "lastModified" -> (param.result as? Long ?: 0L) == 0L
                    else -> param.result == false
                }
                if (!needsFallback) return

                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated || isWhitelisted(path, rule.whitelistedFolders)) return
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val target = resolveSandboxTargetForPath(sandboxRoot, path)
                    val rel = relativeToSandbox(sandboxRoot, target)
                    if (rel.isEmpty()) {
                        when (methodName) {
                            "exists", "isDirectory", "canRead" -> param.result = true
                            "lastModified" -> param.result = System.currentTimeMillis()
                        }
                        return
                    }
                    // When sandboxRoot is already directly readable in-process, a false/0 result means
                    // the file genuinely does not exist (ENOENT) — avoid firing Binder IPC on every probe.
                    if (sandboxRoot.exists() && sandboxRoot.canRead()) {
                        return
                    }
                    val stat = callProvider(
                        IsoVaultConfigProvider.METHOD_STAT_SANDBOX,
                        pkg,
                        Bundle().apply { putString("rel", rel) }
                    ) ?: return
                    if (stat.getBoolean("exists", false)) {
                        when (methodName) {
                            "exists" -> param.result = true
                            "isDirectory" -> param.result = stat.getBoolean("isDirectory", false)
                            "isFile" -> param.result = stat.getBoolean("isFile", false)
                            "canRead" -> param.result = stat.getBoolean("canRead", true)
                            "length" -> param.result = stat.getLong("length", 0L)
                            "lastModified" -> param.result = stat.getLong("lastModified", 0L)
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }
        try {
            for (m in listOf("exists", "isDirectory", "isFile", "canRead", "length", "lastModified")) {
                XposedHelpers.findAndHookMethod(File::class.java, m, fileStatFallbackHook)
            }
        } catch (_: Throwable) {}

        // 6C. Hook File.getCanonicalPath() and File.getCanonicalFile() for vault paths.
        // On Android 10–16, Bionic's realpath() calls lstat("/data") and lstat("/data/local"),
        // which SELinux blocks with EACCES for untrusted_app. We also handle vault paths even when
        // isHandlingHook is true so internal File.mkdirs() or canonicalPath calls never hit realpath("/data").
        val canonicalPathHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val file = param.thisObject as? File ?: return
                val rawPath = file.path
                if (IsolationRuleManager.isVaultPath(rawPath)) {
                    val cleanAbs = IsolationRuleManager.normalizeLexicalAbsolutePath(rawPath)
                    param.result = if (param.method.name == "getCanonicalFile") {
                        File(cleanAbs)
                    } else {
                        cleanAbs
                    }
                    return
                }
                if (isHandlingHook.get() == true) return
                if (!isSandboxOrInterceptedPath(pkg, rawPath)) return
                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated || isWhitelisted(rawPath, rule.whitelistedFolders)) return
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val target = resolveSandboxTargetForPath(sandboxRoot, rawPath)
                    val cleanAbs = target.absolutePath
                    param.result = if (param.method.name == "getCanonicalFile") {
                        File(cleanAbs)
                    } else {
                        cleanAbs
                    }
                } catch (_: Throwable) {
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }
        try {
            XposedHelpers.findAndHookMethod(File::class.java, "getCanonicalPath", canonicalPathHook)
            XposedHelpers.findAndHookMethod(File::class.java, "getCanonicalFile", canonicalPathHook)
        } catch (_: Throwable) {}

        // 7. BitmapFactory.decodeFile -> redirect to sandbox file, falling back to Provider PFD only if needed
        try {
            XposedBridge.hookAllMethods(
                BitmapFactory::class.java,
                "decodeFile",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        val path = param.args.firstOrNull() as? String ?: return
                        if (isSandboxOrInterceptedPath(pkg, path)) {
                            isHandlingHook.set(true)
                            try {
                                val rule = resolveRuleForPackage(pkg)
                                if (!rule.isIsolated || isWhitelisted(path, rule.whitelistedFolders)) return
                                val sandboxRoot = getOrCreateSandboxRoot(pkg)
                                val targetFile = resolveSandboxTargetForPath(sandboxRoot, path)
                                param.args[0] = targetFile.absolutePath
                                if (!targetFile.exists() || !targetFile.canRead()) {
                                    val rel = relativeToSandbox(sandboxRoot, targetFile)
                                    val opts = param.args.getOrNull(1) as? BitmapFactory.Options
                                    openProviderPfd(pkg, rel, "r")?.use { pfd ->
                                        param.result = BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, opts)
                                    }
                                }
                            } finally {
                                isHandlingHook.set(false)
                            }
                        }
                    }
                }
            )
        } catch (_: Throwable) {}
    }

    /**
     * LAYER 5: Low-Level OS & libcore.io Bridge Hooks + readlink virtualization + StatFs guard.
     * Redirects paths to the hidden sandbox at native kernel speed first, and falls back to
     * IsoVaultConfigProvider + Os.dup() if the kernel open fails (e.g. cross-UID file under scoped storage).
     */
    private fun attachLowLevelOsHooks(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String,
        initialRule: IsolationRuleManager.AppRule
    ) {
        val nativeOpenHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val path = param.args.firstOrNull() as? String ?: return
                if (!isSandboxOrInterceptedPath(pkg, path)) return

                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated || isWhitelisted(path, rule.whitelistedFolders)) return
                    val isIoBridge = param.method.declaringClass.name.contains("IoBridge")
                    val flags = param.args.getOrNull(1) as? Int ?: 0
                    val isWrite = (flags and (
                        android.system.OsConstants.O_WRONLY or
                            android.system.OsConstants.O_RDWR or
                            android.system.OsConstants.O_CREAT or
                            android.system.OsConstants.O_TRUNC or
                            android.system.OsConstants.O_APPEND
                        )) != 0
                    if (isWrite && rule.mode == IsolationMode.READ_ONLY) {
                        param.throwable = if (isIoBridge) {
                            FileNotFoundException("Blocked write in View Only mode: $path")
                        } else {
                            android.system.ErrnoException("open", android.system.OsConstants.EACCES)
                        }
                        return
                    }

                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val targetFile = try {
                        if (rule.blockRootPollution && IsolationRuleManager.isRootPollution(path)) {
                            val rel = IsolationRuleManager.extractRelative(path).ifEmpty { "quarantined" }
                            IsolationRuleManager.resolveSafeChild(sandboxRoot, ".quarantine/$rel")
                        } else {
                            resolveSandboxTargetForPath(sandboxRoot, path)
                        }
                    } catch (se: SecurityException) {
                        param.throwable = if (isIoBridge) {
                            FileNotFoundException(se.message)
                        } else {
                            android.system.ErrnoException("open", android.system.OsConstants.EACCES)
                        }
                        return
                    }
                    if (isWrite) {
                        try {
                            targetFile.parentFile?.let {
                                IsolationRuleManager.mkdirsInVault(it, sandboxRoot)
                                IsolationRuleManager.makeWorldAccessibleInVault(it, sandboxRoot)
                            }
                        } catch (_: Throwable) {}
                        if (param.args.size >= 3 && param.args[2] is Int) {
                            param.args[2] = 438 // 0666 so created files in vault are readable by Hollow Mount File Manager
                        }
                    }
                    param.args[0] = targetFile.absolutePath
                } finally {
                    isHandlingHook.set(false)
                }
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val path = param.args.firstOrNull() as? String ?: return
                if (!isSandboxOrInterceptedPath(pkg, path)) return

                val flags = param.args.getOrNull(1) as? Int ?: 0
                val isWrite = (flags and (
                    android.system.OsConstants.O_WRONLY or
                        android.system.OsConstants.O_RDWR or
                        android.system.OsConstants.O_CREAT or
                        android.system.OsConstants.O_TRUNC or
                        android.system.OsConstants.O_APPEND
                    )) != 0

                if (param.throwable == null) {
                    if (isWrite) {
                        isHandlingHook.set(true)
                        try {
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            IsolationRuleManager.makeWorldAccessibleInVault(File(path), sandboxRoot)
                        } catch (_: Throwable) {
                        } finally {
                            isHandlingHook.set(false)
                        }
                    }
                    return
                }

                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated || (isWrite && rule.mode == IsolationMode.READ_ONLY)) return
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val targetFile = try {
                        resolveSandboxTargetForPath(sandboxRoot, path)
                    } catch (_: SecurityException) {
                        return
                    }
                    val rel = relativeToSandbox(sandboxRoot, targetFile)
                    val mode = when {
                        !isWrite -> "r"
                        (flags and android.system.OsConstants.O_APPEND) != 0 -> "wa"
                        (flags and android.system.OsConstants.O_TRUNC) != 0 -> "rwt"
                        else -> "rw"
                    }
                    val pfd = openProviderPfd(pkg, rel, mode) ?: return
                    try {
                        val dupFd = android.system.Os.dup(pfd.fileDescriptor)
                        param.throwable = null
                        param.result = dupFd
                    } finally {
                        try { pfd.close() } catch (_: Throwable) {}
                    }
                } catch (_: Throwable) {
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }

        try {
            val ioBridgeClass = XposedHelpers.findClass("libcore.io.IoBridge", null)
            XposedBridge.hookAllMethods(ioBridgeClass, "open", nativeOpenHook)
        } catch (_: Throwable) {}

        try {
            val blockGuardOsClass = XposedHelpers.findClass("libcore.io.BlockGuardOs", null)
            XposedBridge.hookAllMethods(blockGuardOsClass, "open", nativeOpenHook)

            // Hook single-path BlockGuardOs methods (stat, lstat, access, mkdir, remove, unlink)
            val osSinglePathHook = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (isHandlingHook.get() == true) return
                    val path = param.args.firstOrNull() as? String ?: return
                    val methodName = param.method.name
                    val isMutating = methodName == "mkdir" || methodName == "remove" || methodName == "unlink"
                    if (!isSandboxOrInterceptedPath(pkg, path)) return

                    isHandlingHook.set(true)
                    try {
                        val rule = resolveRuleForPackage(pkg)
                        if (!rule.isIsolated || isWhitelisted(path, rule.whitelistedFolders)) return
                        if (isMutating && rule.mode == IsolationMode.READ_ONLY) {
                            param.throwable = android.system.ErrnoException(methodName, android.system.OsConstants.EACCES)
                            return
                        }
                        val sandboxRoot = getOrCreateSandboxRoot(pkg)
                        val targetFile = try {
                            resolveSandboxTargetForPath(sandboxRoot, path)
                        } catch (_: SecurityException) {
                            param.throwable = android.system.ErrnoException(methodName, android.system.OsConstants.EACCES)
                            return
                        }
                        if (methodName == "mkdir") {
                            try {
                                targetFile.parentFile?.let {
                                    IsolationRuleManager.mkdirsInVault(it, sandboxRoot)
                                    IsolationRuleManager.makeWorldAccessibleInVault(it, sandboxRoot)
                                }
                            } catch (_: Throwable) {}
                            if (param.args.size >= 2 && param.args[1] is Int) {
                                param.args[1] = 511 // 0777
                            }
                        }
                        param.args[0] = targetFile.absolutePath
                    } finally {
                        isHandlingHook.set(false)
                    }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    if (isHandlingHook.get() == true) return
                    val methodName = param.method.name
                    val path = param.args.firstOrNull() as? String ?: return
                    if (!IsolationRuleManager.isVaultPath(path)) return
                    isHandlingHook.set(true)
                    try {
                        val sandboxRoot = getOrCreateSandboxRoot(pkg)
                        if (param.throwable == null && methodName == "mkdir") {
                            IsolationRuleManager.makeWorldAccessibleInVault(File(path), sandboxRoot)
                            return
                        }
                        if (param.throwable == null && methodName == "access" && param.result == false) {
                            val rule = resolveRuleForPackage(pkg)
                            if (!rule.isIsolated) return
                            val targetFile = resolveSandboxTargetForPath(sandboxRoot, path)
                            val rel = relativeToSandbox(sandboxRoot, targetFile)
                            val mode = param.args.getOrNull(1) as? Int ?: 0
                            if ((mode and android.system.OsConstants.W_OK) != 0 && rule.mode == IsolationMode.READ_ONLY) {
                                return
                            }
                            if (rel.isEmpty()) {
                                param.result = true
                                return
                            }
                            if (sandboxRoot.exists() && sandboxRoot.canRead()) {
                                return
                            }
                            val stat = callProvider(
                                IsoVaultConfigProvider.METHOD_STAT_SANDBOX,
                                pkg,
                                Bundle().apply { putString("rel", rel) }
                            )
                            if (stat?.getBoolean("exists", false) == true) {
                                param.result = true
                            }
                            return
                        }
                        if (param.throwable != null) {
                            val errno = (param.throwable as? android.system.ErrnoException)?.errno
                            val isEnoent = errno == android.system.OsConstants.ENOENT
                            val rule = resolveRuleForPackage(pkg)
                            if (!rule.isIsolated) return
                            val targetFile = resolveSandboxTargetForPath(sandboxRoot, path)
                            val rel = relativeToSandbox(sandboxRoot, targetFile)
                            when (methodName) {
                                "mkdir", "remove", "unlink" -> {
                                    if (rule.mode == IsolationMode.READ_ONLY) return
                                    if (methodName != "mkdir" && isEnoent && sandboxRoot.exists() && sandboxRoot.canRead()) {
                                        return
                                    }
                                    val providerMethod = if (methodName == "mkdir") {
                                        IsoVaultConfigProvider.METHOD_MKDIR_SANDBOX
                                    } else {
                                        IsoVaultConfigProvider.METHOD_DELETE_SANDBOX
                                    }
                                    val ok = callProvider(
                                        providerMethod,
                                        pkg,
                                        Bundle().apply { putString("rel", rel) }
                                    )?.getBoolean("ok", false) == true
                                    if (ok) {
                                        param.throwable = null
                                        param.result = null
                                    }
                                }
                                "access" -> {
                                    val mode = param.args.getOrNull(1) as? Int ?: 0
                                    if ((mode and android.system.OsConstants.W_OK) != 0 && rule.mode == IsolationMode.READ_ONLY) {
                                        param.throwable = null
                                        param.result = false
                                        return
                                    }
                                    if (rel.isEmpty()) {
                                        param.throwable = null
                                        param.result = true
                                        return
                                    }
                                    if (isEnoent && sandboxRoot.exists() && sandboxRoot.canRead()) {
                                        param.throwable = null
                                        param.result = false
                                        return
                                    }
                                    val stat = callProvider(
                                        IsoVaultConfigProvider.METHOD_STAT_SANDBOX,
                                        pkg,
                                        Bundle().apply { putString("rel", rel) }
                                    )
                                    param.throwable = null
                                    param.result = stat?.getBoolean("exists", false) == true
                                }
                                "stat", "lstat" -> {
                                    if (rel.isEmpty()) {
                                        param.throwable = null
                                        param.result = android.system.Os.stat("/storage/emulated/0")
                                        return
                                    }
                                    if (isEnoent && sandboxRoot.exists() && sandboxRoot.canRead()) {
                                        return
                                    }
                                    val stat = callProvider(
                                        IsoVaultConfigProvider.METHOD_STAT_SANDBOX,
                                        pkg,
                                        Bundle().apply { putString("rel", rel) }
                                    )
                                    if (stat == null || !stat.getBoolean("exists", false)) {
                                        param.throwable = android.system.ErrnoException(methodName, android.system.OsConstants.ENOENT)
                                        return
                                    }
                                    if (stat.getBoolean("isDirectory", false)) {
                                        param.throwable = null
                                        param.result = android.system.Os.stat("/storage/emulated/0")
                                        return
                                    }
                                    openProviderPfd(pkg, rel, "r")?.use { pfd ->
                                        param.throwable = null
                                        param.result = android.system.Os.fstat(pfd.fileDescriptor)
                                    }
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    } finally {
                        isHandlingHook.set(false)
                    }
                }
            }
            for (m in listOf("stat", "lstat", "access", "mkdir", "remove", "unlink")) {
                XposedBridge.hookAllMethods(blockGuardOsClass, m, osSinglePathHook)
            }

            // Hook BlockGuardOs.rename(oldPath, newPath) for WhatsApp/Telegram media downloads & camera saves
            val osRenameHook = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (isHandlingHook.get() == true) return
                    val oldPath = param.args.getOrNull(0) as? String ?: return
                    val newPath = param.args.getOrNull(1) as? String ?: return
                    val interceptOld = isSandboxOrInterceptedPath(pkg, oldPath)
                    val interceptNew = isSandboxOrInterceptedPath(pkg, newPath)
                    if (!interceptOld && !interceptNew) return

                    isHandlingHook.set(true)
                    try {
                        val rule = resolveRuleForPackage(pkg)
                        if (!rule.isIsolated) return
                        if (rule.mode == IsolationMode.READ_ONLY) {
                            param.throwable = android.system.ErrnoException("rename", android.system.OsConstants.EACCES)
                            return
                        }
                        val sandboxRoot = getOrCreateSandboxRoot(pkg)
                        val resolvedOld = if (interceptOld && !isWhitelisted(oldPath, rule.whitelistedFolders)) {
                            resolveSandboxTargetForPath(sandboxRoot, oldPath).absolutePath
                        } else {
                            oldPath
                        }
                        val resolvedNew = if (interceptNew && !isWhitelisted(newPath, rule.whitelistedFolders)) {
                            val t = resolveSandboxTargetForPath(sandboxRoot, newPath)
                            try { t.parentFile?.let { IsolationRuleManager.mkdirsInVault(it, sandboxRoot) } } catch (_: Throwable) {}
                            t.absolutePath
                        } else {
                            newPath
                        }
                        param.args[0] = resolvedOld
                        param.args[1] = resolvedNew

                        // If moving from the app's own private /data/user or /data/data into the vault, copy + delete
                        if ((resolvedOld.startsWith("/data/user/") || resolvedOld.startsWith("/data/data/")) &&
                            !IsolationRuleManager.isVaultPath(resolvedOld) &&
                            IsolationRuleManager.isVaultPath(resolvedNew)
                        ) {
                            val srcFile = File(resolvedOld)
                            val dstFile = File(resolvedNew)
                            if (srcFile.exists() && srcFile.isFile) {
                                var copied = false
                                try {
                                    dstFile.parentFile?.let { IsolationRuleManager.mkdirsInVault(it, sandboxRoot) }
                                    srcFile.inputStream().use { inp ->
                                        dstFile.outputStream().use { out -> inp.copyTo(out) }
                                    }
                                    IsolationRuleManager.makeWorldAccessibleInVault(dstFile, sandboxRoot)
                                    copied = true
                                } catch (_: Throwable) {
                                    val toRel = relativeToSandbox(sandboxRoot, dstFile)
                                    openProviderPfd(pkg, toRel, "rwt")?.use { pfd ->
                                        srcFile.inputStream().use { inp ->
                                            ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { out -> inp.copyTo(out) }
                                        }
                                        copied = true
                                    }
                                }
                                if (copied) {
                                    srcFile.delete()
                                    param.result = null
                                }
                            }
                        }
                    } catch (_: SecurityException) {
                        param.throwable = android.system.ErrnoException("rename", android.system.OsConstants.EACCES)
                    } catch (_: Throwable) {
                    } finally {
                        isHandlingHook.set(false)
                    }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    if (isHandlingHook.get() == true) return
                    val oldPath = param.args.getOrNull(0) as? String ?: return
                    val newPath = param.args.getOrNull(1) as? String ?: return
                    if (!IsolationRuleManager.isVaultPath(newPath)) return
                    isHandlingHook.set(true)
                    try {
                        val sandboxRoot = getOrCreateSandboxRoot(pkg)
                        if (param.throwable == null) {
                            IsolationRuleManager.makeWorldAccessibleInVault(File(newPath), sandboxRoot)
                        } else {
                            val fromRel = relativeToSandbox(sandboxRoot, File(oldPath))
                            val toRel = relativeToSandbox(sandboxRoot, File(newPath))
                            val ok = callProvider(
                                IsoVaultConfigProvider.METHOD_RENAME_SANDBOX,
                                pkg,
                                Bundle().apply {
                                    putString("fromRel", fromRel)
                                    putString("toRel", toRel)
                                }
                            )?.getBoolean("ok", false) == true
                            if (ok) {
                                param.throwable = null
                                param.result = null
                            }
                        }
                    } catch (_: Throwable) {
                    } finally {
                        isHandlingHook.set(false)
                    }
                }
            }
            XposedBridge.hookAllMethods(blockGuardOsClass, "rename", osRenameHook)

            // Virtualize /proc/self/fd/<fd> readlink so it matches File.getCanonicalPath(), _data, and getExternalStorageDirectory()
            val readlinkHook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val res = param.result as? String ?: return
                    if (IsolationRuleManager.isVaultPath(res)) {
                        val rel = IsolationRuleManager.extractRelative(res)
                        val sandboxRoot = getOrCreateSandboxRoot(pkg)
                        param.result = if (rel.isNotEmpty()) {
                            File(sandboxRoot, rel).absolutePath
                        } else {
                            sandboxRoot.absolutePath
                        }
                    }
                }
            }
            XposedBridge.hookAllMethods(blockGuardOsClass, "readlink", readlinkHook)
            XposedBridge.hookAllMethods(android.system.Os::class.java, "readlink", readlinkHook)

            // Virtualize statvfs so StatFs / File.getUsableSpace / File.getFreeSpace never fail with ENOENT on uncreated sandbox subdirectories
            val statvfsHook = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val rawPath = param.args.firstOrNull() as? String ?: return
                    if (isSandboxOrInterceptedPath(pkg, rawPath)) {
                        param.args[0] = "/storage/emulated/0"
                    }
                }
            }
            XposedBridge.hookAllMethods(blockGuardOsClass, "statvfs", statvfsHook)
        } catch (_: Throwable) {}

        // Ensure StatFs and StatFs.restat never fail on virtual sandbox paths (prevents WhatsApp & NagramXF storage errors)
        val statFsPathHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val rawPath = param.args.firstOrNull() as? String ?: return
                if (isSandboxOrInterceptedPath(pkg, rawPath)) {
                    param.args[0] = "/storage/emulated/0"
                }
            }
        }
        try {
            XposedHelpers.findAndHookConstructor(StatFs::class.java, String::class.java, statFsPathHook)
            XposedHelpers.findAndHookMethod(StatFs::class.java, "restat", String::class.java, statFsPathHook)
        } catch (_: Throwable) {}
    }

    /**
     * Environment external storage getters & state redirection.
     */
    private fun attachEnvironmentHooks(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String,
        initialRule: IsolationRuleManager.AppRule
    ) {
        try {
            XposedHelpers.findAndHookMethod(
                "android.os.Environment",
                lpparam.classLoader,
                "getExternalStorageDirectory",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        if (isVolumeMounted()) return
                        val rule = resolveRuleForPackage(pkg)
                        if (!rule.isIsolated) return
                        isHandlingHook.set(true)
                        try {
                            param.result = getOrCreateSandboxRoot(pkg)
                        } finally {
                            isHandlingHook.set(false)
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        try {
            XposedHelpers.findAndHookMethod(
                "android.os.Environment",
                lpparam.classLoader,
                "getExternalStoragePublicDirectory",
                String::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        val rule = resolveRuleForPackage(pkg)
                        if (!rule.isIsolated) return
                        val type = param.args[0] as? String ?: "Files"
                        if (isVolumeMounted()) return
                        isHandlingHook.set(true)
                        try {
                            if (isWhitelisted(type, rule.whitelistedFolders)) return
                            val cleanType = IsolationRuleManager.sanitizeRelative(type).ifEmpty { "Files" }
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val subDir = try {
                                IsolationRuleManager.resolveSafeChild(sandboxRoot, cleanType)
                            } catch (_: Throwable) {
                                File(sandboxRoot, cleanType)
                            }
                            if (rule.mode != IsolationMode.READ_ONLY && !subDir.exists()) {
                                try {
                                    if (!IsolationRuleManager.mkdirsInVault(subDir, sandboxRoot)) {
                                        callProvider(
                                            IsoVaultConfigProvider.METHOD_MKDIR_SANDBOX,
                                            pkg,
                                            Bundle().apply { putString("rel", cleanType) }
                                        )
                                    }
                                } catch (_: Throwable) {}
                            }
                            param.result = subDir
                        } finally {
                            isHandlingHook.set(false)
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        // Always report external storage as MEDIA_MOUNTED so WhatsApp, NagramXF & Snapchat never complain about unmounted SD card
        val mountedStateHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val rule = resolveRuleForPackage(pkg)
                if (!rule.isIsolated) return
                param.result = Environment.MEDIA_MOUNTED
            }
        }
        try {
            XposedBridge.hookAllMethods(Environment::class.java, "getExternalStorageState", mountedStateHook)
            XposedBridge.hookAllMethods(Environment::class.java, "getStorageState", mountedStateHook)
        } catch (_: Throwable) {}

        val emulatedTrueHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val rule = resolveRuleForPackage(pkg)
                if (!rule.isIsolated) return
                param.result = true
            }
        }
        val removableFalseHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val rule = resolveRuleForPackage(pkg)
                if (!rule.isIsolated) return
                param.result = false
            }
        }
        try {
            XposedBridge.hookAllMethods(Environment::class.java, "isExternalStorageEmulated", emulatedTrueHook)
            XposedBridge.hookAllMethods(Environment::class.java, "isExternalStorageRemovable", removableFalseHook)
        } catch (_: Throwable) {}

        // Virtualize StorageManager.getStorageVolume(File), StorageManager.getUuidForPath(File),
        // and MediaStore.getVolumeName(File) so passing a /data/local/<vault> File never returns null
        // or throws IllegalArgumentException / FileNotFoundException in NagramXF or WhatsApp.
        val rewriteVaultFileArgToEmulatedHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val idx = param.args.indexOfFirst { it is File }
                if (idx >= 0) {
                    val f = param.args[idx] as File
                    if (IsolationRuleManager.isVaultPath(f.path)) {
                        val wasHandling = isHandlingHook.get() == true
                        isHandlingHook.set(true)
                        try {
                            param.args[idx] = File("/storage/emulated/0")
                        } finally {
                            isHandlingHook.set(wasHandling)
                        }
                    }
                }
            }
        }
        try {
            val storageManagerClass = android.os.storage.StorageManager::class.java
            XposedBridge.hookAllMethods(storageManagerClass, "getStorageVolume", rewriteVaultFileArgToEmulatedHook)
            XposedBridge.hookAllMethods(storageManagerClass, "getUuidForPath", rewriteVaultFileArgToEmulatedHook)
            XposedBridge.hookAllMethods(storageManagerClass, "getAllocationBytes", rewriteVaultFileArgToEmulatedHook)
            XposedBridge.hookAllMethods(storageManagerClass, "getCacheQuotaBytes", rewriteVaultFileArgToEmulatedHook)
            XposedBridge.hookAllMethods(storageManagerClass, "getCacheSizeBytes", rewriteVaultFileArgToEmulatedHook)
        } catch (_: Throwable) {}
        try {
            XposedBridge.hookAllMethods(MediaStore::class.java, "getVolumeName", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val f = param.args.firstOrNull() as? File ?: return
                    if (IsolationRuleManager.isVaultPath(f.path)) {
                        param.result = "external_primary"
                    }
                }
            })
        } catch (_: Throwable) {}

        // Preserve app-private external dirs (/storage/emulated/0/Android/data/<pkg>/files & cache, /Android/obb/<pkg>)
        // so ContextImpl.ensureExternalDirsExistOrFilter never passes /data/local/... to StorageManager.mkdirs()
        // and NagramXF's EnvUtil.rootDirectories / availableDirectories[2] always receive valid non-null paths.
        val passthroughAppDirsHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val prev = isHandlingHook.get() == true
                param.setObjectExtra("prev_handling", prev)
                isHandlingHook.set(true)
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                val prev = param.getObjectExtra("prev_handling") as? Boolean ?: false
                isHandlingHook.set(prev)
            }
        }
        val appPrivateDirMethods = listOf(
            "getExternalFilesDir",
            "getExternalFilesDirs",
            "getExternalCacheDir",
            "getExternalCacheDirs",
            "getObbDir",
            "getObbDirs"
        )
        try {
            val contextImplClass = XposedHelpers.findClass("android.app.ContextImpl", lpparam.classLoader)
            for (m in appPrivateDirMethods) {
                try { XposedBridge.hookAllMethods(contextImplClass, m, passthroughAppDirsHook) } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
        for (m in appPrivateDirMethods) {
            try { XposedBridge.hookAllMethods(android.content.ContextWrapper::class.java, m, passthroughAppDirsHook) } catch (_: Throwable) {}
        }

        // Redirect Context.getExternalMediaDirs() -> sandboxRoot/Android/media/<pkg> in beforeHookedMethod
        // so ContextImpl never invokes StorageManager.mkdirs() on /data/local/... and WhatsApp & NagramXF
        // always write their Android/media/<pkg> tree into the isolated vault drive.
        val externalMediaDirsHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                if (isVolumeMounted()) return
                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated) return
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val relMedia = "Android/media/$pkg"
                    val mediaDir = try {
                        IsolationRuleManager.resolveSafeChild(sandboxRoot, relMedia)
                    } catch (_: Throwable) {
                        File(sandboxRoot, relMedia)
                    }
                    if (rule.mode != IsolationMode.READ_ONLY && (!mediaDir.exists() || !mediaDir.canWrite())) {
                        try {
                            if (IsolationRuleManager.mkdirsInVault(mediaDir, sandboxRoot) && mediaDir.canWrite()) {
                                IsolationRuleManager.makeWorldAccessibleInVault(mediaDir, sandboxRoot)
                            } else {
                                callProvider(
                                    IsoVaultConfigProvider.METHOD_MKDIR_SANDBOX,
                                    pkg,
                                    Bundle().apply { putString("rel", relMedia) }
                                )
                            }
                        } catch (_: Throwable) {}
                    }
                    param.result = arrayOf(mediaDir)
                } catch (_: Throwable) {
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }
        try {
            val contextImplClass = XposedHelpers.findClass("android.app.ContextImpl", lpparam.classLoader)
            XposedBridge.hookAllMethods(contextImplClass, "getExternalMediaDirs", externalMediaDirsHook)
        } catch (_: Throwable) {}
        try {
            XposedBridge.hookAllMethods(android.content.ContextWrapper::class.java, "getExternalMediaDirs", externalMediaDirsHook)
        } catch (_: Throwable) {}
    }

    private fun isMediaRelativeFolder(rel: String): Boolean {
        val lower = rel.lowercase()
        return lower == "dcim" || lower.startsWith("dcim/") ||
            lower == "pictures" || lower.startsWith("pictures/") ||
            lower == "movies" || lower.startsWith("movies/") ||
            lower == "music" || lower.startsWith("music/")
    }

    private fun shouldInterceptPath(pkg: String, path: String): Boolean {
        if (!IsolationRuleManager.shouldInterceptExternalPath(pkg, path)) return false
        // A root volume is mounted over the storage root: the kernel already isolates this app.
        if (isVolumeMounted()) return false
        return true
    }

    @Volatile private var volumeMounted = false
    @Volatile private var volumeCheckedAtMs = 0L

    private fun isVolumeMounted(): Boolean {
        val now = System.currentTimeMillis()
        if (now - volumeCheckedAtMs < 2500L) return volumeMounted
        val wasHandling = isHandlingHook.get() == true
        isHandlingHook.set(true) // keep our own File hooks out of this probe
        try {
            volumeMounted = File("/storage/emulated/0/${MountManager.VOLUME_MARKER}").exists()
        } catch (_: Throwable) {
            volumeMounted = false
        } finally {
            isHandlingHook.set(wasHandling)
        }
        volumeCheckedAtMs = now
        return volumeMounted
    }

    private fun isWhitelisted(path: String, whitelistedFolders: Set<String>): Boolean {
        for (wf in whitelistedFolders) {
            if (wf.isNotBlank() && path.contains("/$wf", ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    /**
     * Resolves and initializes the canonical drive root
     * (`/data/local/<folderName>/Hollow_Drive` or `/data/local/<folderName>/Drives/<pkg>`) for [pkg]
     * based on its active [IsolationMode].
     */
    private fun getOrCreateSandboxRoot(pkg: String): File {
        val rule = resolveRuleForPackage(pkg)
        val root = IsolationRuleManager.getAppProcessDriveRoot(pkg, rule.mode)
        return IsolationRuleManager.initializeDriveStructure(root, pkg)
    }

    private fun redirectPathForApp(
        pkg: String,
        originalPath: String,
        fallbackRule: IsolationRuleManager.AppRule
    ): String {
        val rule = resolveRuleForPackage(pkg)
        if (!rule.isIsolated) return originalPath

        val norm = originalPath.replace("\\", "/")
        if (isWhitelisted(norm, rule.whitelistedFolders)) {
            return originalPath
        }

        val relative = IsolationRuleManager.extractRelative(norm)
        val sandboxRoot = getOrCreateSandboxRoot(pkg)

        if (rule.blockRootPollution && IsolationRuleManager.isRootPollution(norm)) {
            val cleanRel = relative.ifEmpty { "quarantined" }
            return try {
                IsolationRuleManager.resolveSafeChild(sandboxRoot, ".quarantine/$cleanRel").absolutePath
            } catch (_: Throwable) {
                File(sandboxRoot, ".quarantine/$cleanRel").absolutePath
            }
        }

        val targetFile = try {
            IsolationRuleManager.resolveSafeChild(sandboxRoot, relative)
        } catch (_: SecurityException) {
            return sandboxRoot.absolutePath
        }

        return targetFile.absolutePath
    }
}
