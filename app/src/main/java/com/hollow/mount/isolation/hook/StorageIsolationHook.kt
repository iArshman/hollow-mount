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
        private var lastRuleFetchMs: Long = 0L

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

        val rule = resolveRuleForPackage(pkg)
        if (!rule.isIsolated) {
            XposedBridge.log("[IsoVault] Skipping storage hooks for $pkg (not isolated)")
            return
        }

        if (!storageHooksAttachedInProcess.compareAndSet(false, true)) {
            return
        }

        XposedBridge.log("[IsoVault] >>> ACTIVATING FULL ISOLATION FOR: $pkg (Mode: ${rule.mode}) <<<")
        Log.i(TAG, "[IsoVault] Activating full isolation for $pkg (Mode: ${rule.mode})")

        try {
            attachMediaStoreAndProviderHooks(lpparam, pkg)
            attachPickerInterceptorHooks(lpparam, pkg)
            attachSnapchatAndGallerySqliteHooks(lpparam, pkg)
            attachFileHooks(lpparam, pkg, rule)
            attachLowLevelOsHooks(lpparam, pkg, rule)
            attachEnvironmentHooks(lpparam, pkg, rule)
        } catch (t: Throwable) {
            XposedBridge.log("[IsoVault] Error attaching hooks to $pkg: ${t.message}")
            Log.e(TAG, "Error attaching hooks to $pkg", t)
        }
    }

    private fun registerSandboxMedia(file: File): Long {
        for ((id, f) in virtualMediaMap) {
            if (f.absolutePath == file.absolutePath) {
                return id
            }
        }
        val id = nextVirtualId.incrementAndGet()
        virtualMediaMap[id] = file
        val uriStr = "content://media/external/images/media/$id"
        virtualUriMap[uriStr] = file
        virtualUriMap["content://media/external/video/media/$id"] = file
        virtualUriMap["content://media/external/audio/media/$id"] = file
        virtualUriMap["content://media/external/downloads/$id"] = file
        virtualUriMap["content://media/external/file/$id"] = file
        return id
    }

    private fun resolveRuleForPackage(pkg: String): IsolationRuleManager.AppRule {
        val now = System.currentTimeMillis()
        val existing = cachedRule
        if (existing != null && existing.packageName == pkg && (now - lastRuleFetchMs) < 2500L) {
            return existing
        }

        val resolved = fetchRuleInternal(pkg)
        cachedRule = resolved
        lastRuleFetchMs = now
        return resolved
    }

    private fun fetchRuleInternal(pkg: String): IsolationRuleManager.AppRule {
        // 1. Try live IPC call to IsoVaultConfigProvider
        try {
            val app = AndroidAppHelper.currentApplication()
            if (app != null) {
                val bundle = app.contentResolver.call(
                    Uri.parse(PROVIDER_URI),
                    "check_isolated",
                    pkg,
                    null
                )
                if (bundle != null && bundle.getBoolean("isConfigured", false)) {
                    val explicitlyDisabled = bundle.getBoolean("explicitlyDisabled", false)
                    val isolated = bundle.getBoolean("isIsolated", true) && !explicitlyDisabled
                    val modeStr = bundle.getString("mode", "SHARED_WORKSPACE") ?: "SHARED_WORKSPACE"
                    val mode = try { IsolationMode.valueOf(modeStr) } catch (_: Exception) { IsolationMode.SHARED_WORKSPACE }
                    val pollution = bundle.getBoolean("blockPollution", true)
                    val whitelistStr = bundle.getString("whitelistedFolders", "") ?: ""
                    val whitelist = whitelistStr.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
                    val picker = parsePickerPolicy(bundle.getString("pickerPolicy"))
                    return IsolationRuleManager.AppRule(pkg, isolated, mode, pollution, whitelist, picker)
                }
            }
        } catch (_: Throwable) {}

        // 2. Try XSharedPreferences
        try {
            val prefs = xSharedPrefs ?: XSharedPreferences(MODULE_PKG, IsolationRuleManager.PREFS_NAME).also {
                xSharedPrefs = it
            }
            prefs.reload()
            if (prefs.getBoolean("${pkg}_configured", false)) {
                val explicitlyDisabled = prefs.getBoolean("${pkg}_explicitly_disabled", false)
                val isolated = prefs.getBoolean("${pkg}_isolated", true) && !explicitlyDisabled
                val modeStr = prefs.getString("${pkg}_mode", "SHARED_WORKSPACE") ?: "SHARED_WORKSPACE"
                val mode = try { IsolationMode.valueOf(modeStr) } catch (_: Exception) { IsolationMode.SHARED_WORKSPACE }
                val pollution = prefs.getBoolean("${pkg}_pollution", true)
                val whitelistStr = prefs.getString("${pkg}_whitelist", "") ?: ""
                val whitelist = whitelistStr.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
                val picker = parsePickerPolicy(prefs.getString(IsolationRuleManager.KEY_PICKER_POLICY, null))
                return IsolationRuleManager.AppRule(pkg, isolated, mode, pollution, whitelist, picker)
            }
        } catch (_: Throwable) {}

        // 3. Default: connect regular apps in scope to Hollow Drive (SHARED_WORKSPACE),
        //    but do not isolate home launchers by default.
        val isLauncherPkg = pkg.contains("launcher", ignoreCase = true) ||
                pkg == "com.miui.home" ||
                pkg == "com.bbk.launcher2" ||
                pkg == "net.oneplus.launcher"
        return IsolationRuleManager.AppRule(
            packageName = pkg,
            isIsolated = !isLauncherPkg,
            mode = IsolationMode.SHARED_WORKSPACE,
            blockRootPollution = true,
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
            return shouldInterceptPath("", path)
        }
        if (scheme != "content") return false
        val auth = uri.authority?.lowercase() ?: return false
        return auth in MEDIA_AUTHORITIES || auth.startsWith("com.google.android.apps.photos")
    }

    private fun isMediaFile(file: File): Boolean {
        val ext = file.extension.lowercase()
        return ext in setOf(
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic",
            "mp4", "mkv", "3gp", "webm", "avi", "mov",
            "mp3", "m4a", "wav", "ogg", "aac", "flac"
        )
    }

    private class MediaProbe(val width: Int?, val height: Int?, val durationMs: Long?)

    private val probeCache = ConcurrentHashMap<String, MediaProbe>()

    /** Reads the real dimensions / duration of a sandbox media file. Unknown values stay null. */
    private fun probeMedia(file: File, mime: String): MediaProbe {
        val key = "${file.absolutePath}|${file.lastModified()}|${file.length()}"
        probeCache[key]?.let { return it }
        val probe = try {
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
        } catch (_: Throwable) {
            MediaProbe(null, null, null)
        }
        if (probeCache.size > 2000) probeCache.clear()
        probeCache[key] = probe
        return probe
    }

    private fun getMimeTypeFromExtension(ext: String): String {
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "heic" -> "image/heic"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "3gp" -> "video/3gpp"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/x-wav"
            "ogg" -> "audio/ogg"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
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

    /**
     * LAYER 1: Full Virtual MediaStore & ContentProvider Engine.
     * 1. MediaStore.insert / openOutputStream:
     *    Creates files in the app's isolated sandbox and provides writable descriptors.
     *    Apps can save photos, videos, and downloads seamlessly without "Failed to save".
     * 2. MediaStore.query:
     *    Returns files present in the app's isolated sandbox.
     *    Camera roll in WhatsApp/Snapchat shows ONLY the app's isolated media (0 real phone photos).
     * 3. Media reads / thumbnails:
     *    Streams sandbox media to the app while blocking access to real phone media URIs.
     */
    private fun callProvider(method: String, pkg: String, extras: Bundle? = null): Bundle? {
        return try {
            val app = AndroidAppHelper.currentApplication() ?: return null
            app.contentResolver.call(Uri.parse(PROVIDER_URI), method, pkg, extras)
        } catch (_: Throwable) {
            null
        }
    }

    private fun openProviderPfd(pkg: String, relativePath: String, mode: String): ParcelFileDescriptor? {
        return try {
            val app = AndroidAppHelper.currentApplication() ?: return null
            val uri = IsoVaultConfigProvider.buildSandboxFileUri(pkg, relativePath)
            app.contentResolver.openFileDescriptor(uri, mode)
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

    private fun attachMediaStoreAndProviderHooks(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String
    ) {
        // A. MediaStore & ContentProvider QUERIES (Camera Roll & Single Item Lookups)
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

                    data class SandboxMediaEntry(val file: File, val sizeBytes: Long, val lastModifiedMs: Long)

                    val mediaEntries = mutableListOf<SandboxMediaEntry>()
                    val directTarget = virtualUriMap[uri.toString()]
                        ?: singleId?.let { virtualMediaMap[it] }

                    if (directTarget != null) {
                        val rel = relativeToSandbox(sandboxRoot, directTarget)
                        val existsDirect = directTarget.exists()
                        if (existsDirect) {
                            mediaEntries.add(SandboxMediaEntry(directTarget, directTarget.length(), directTarget.lastModified()))
                        } else {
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
                        val wantImagesOnly = uriStrLower.contains("/images/")
                        val wantVideoOnly = uriStrLower.contains("/video/")
                        val wantAudioOnly = uriStrLower.contains("/audio/")

                        // 1. Try direct filesystem scan of the canonical drive
                        try {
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
                            val seen = HashSet<String>()
                            for (dir in searchDirs) {
                                if (dir.exists() && dir.canRead()) {
                                    dir.walkTopDown()
                                        .maxDepth(5)
                                        .filter {
                                            it.isFile &&
                                                !it.name.startsWith(".") &&
                                                isMediaFile(it) &&
                                                seen.add(it.absolutePath)
                                        }
                                        .filter { f ->
                                            val mime = getMimeTypeFromExtension(f.extension.lowercase())
                                            when {
                                                wantImagesOnly -> mime.startsWith("image/")
                                                wantVideoOnly -> mime.startsWith("video/")
                                                wantAudioOnly -> mime.startsWith("audio/")
                                                else -> true
                                            }
                                        }
                                        .take(200)
                                        .forEach { mediaEntries.add(SandboxMediaEntry(it, it.length(), it.lastModified())) }
                                }
                            }
                        } catch (_: Throwable) {}

                        // 2. If Android 16 FUSE restricts direct directory listing for this app's UID,
                        //    query the exact same canonical drive through IsoVaultConfigProvider IPC
                        if (mediaEntries.isEmpty()) {
                            val filterType = when {
                                wantImagesOnly -> "image"
                                wantVideoOnly -> "video"
                                wantAudioOnly -> "audio"
                                else -> "all"
                            }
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
                                    val f = File(sandboxRoot, relPaths[i])
                                    mediaEntries.add(
                                        SandboxMediaEntry(
                                            file = f,
                                            sizeBytes = sizes.getOrElse(i) { 0L },
                                            lastModifiedMs = modifieds.getOrElse(i) { System.currentTimeMillis() }
                                        )
                                    )
                                }
                            }
                        }
                        mediaEntries.sortByDescending { it.lastModifiedMs }
                    }

                    if (mediaEntries.isEmpty()) {
                        param.result = SafeEmptyMatrixCursor(mergedColumns.toTypedArray())
                    } else {
                        val cursor = SafeSandboxMatrixCursor(mergedColumns.toTypedArray())
                        for (entry in mediaEntries.distinctBy { it.file.absolutePath }) {
                            val file = entry.file
                            val virtualId = registerSandboxMedia(file)
                            val ext = file.extension.lowercase()
                            val mime = getMimeTypeFromExtension(ext)
                            val isVideo = mime.startsWith("video/")
                            val isAudio = mime.startsWith("audio/")
                            val probe = probeMedia(file, mime)
                            val relDir = try {
                                file.parentFile?.relativeToOrSelf(sandboxRoot)?.path ?: "Pictures"
                            } catch (_: Throwable) { "Pictures" }

                            val row = arrayOfNulls<Any>(mergedColumns.size)
                            mergedColumns.forEachIndexed { index, col ->
                                row[index] = when (col) {
                                    "_id", "id" -> virtualId
                                    "_data", "data" -> file.absolutePath
                                    "_display_name", "display_name" -> file.name
                                    "_size", "size" -> entry.sizeBytes
                                    "mime_type" -> mime
                                    "date_added" -> entry.lastModifiedMs / 1000
                                    "date_modified" -> entry.lastModifiedMs / 1000
                                    "datetaken" -> entry.lastModifiedMs
                                    "width" -> probe.width ?: 1080
                                    "height" -> probe.height ?: 1920
                                    "orientation" -> 0
                                    "bucket_id" -> relDir.hashCode()
                                    "bucket_display_name" -> file.parentFile?.name ?: "Pictures"
                                    "relative_path" -> if (relDir.endsWith("/")) relDir else "$relDir/"
                                    "duration" -> probe.durationMs ?: 0L
                                    "media_type" -> if (isVideo) 3 else if (isAudio) 2 else 1
                                    "is_pending" -> 0
                                    "is_trashed" -> 0
                                    "is_favorite" -> 0
                                    "volume_name" -> "external_primary"
                                    "owner_package_name" -> pkg
                                    "title" -> file.nameWithoutExtension
                                    else -> null
                                }
                            }
                            cursor.addRow(row)
                        }
                        param.result = cursor
                    }

                    XposedBridge.log("[IsoVault] Media query in $pkg (${mediaEntries.size} sandbox files returned)")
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
                            ?: defaultFolder
                        val cleanRelPath = IsolationRuleManager.sanitizeRelative(rawRelPath).ifEmpty { defaultFolder }
                        val rawName = values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
                            ?: values?.getAsString("_display_name")
                            ?: "media_${System.currentTimeMillis()}.$defaultExt"
                        val safeName = IsolationRuleManager.sanitizeFileName(rawName, "media_${System.currentTimeMillis()}.$defaultExt")
                        val displayName = if (safeName.contains('.')) safeName else "$safeName.$defaultExt"
                        IsolationRuleManager.resolveSafeChild(sandboxRoot, "$cleanRelPath/$displayName")
                    }

                    val createdDirect = try {
                        resolvedTarget.parentFile?.mkdirs()
                        if (!resolvedTarget.exists()) resolvedTarget.createNewFile() else true
                    } catch (_: Throwable) {
                        false
                    }
                    if (!createdDirect) {
                        val rel = relativeToSandbox(sandboxRoot, resolvedTarget)
                        callProvider(
                            IsoVaultConfigProvider.METHOD_CREATE_SANDBOX_FILE,
                            pkg,
                            Bundle().apply { putString("rel", rel) }
                        )
                    }

                    val virtualId = registerSandboxMedia(resolvedTarget)
                    val resultUriStr = when {
                        isVideo -> "content://media/external/video/media/$virtualId"
                        isAudio -> "content://media/external/audio/media/$virtualId"
                        isDownload -> "content://media/external/downloads/$virtualId"
                        uriStrLower.contains("/file") -> "content://media/external/file/$virtualId"
                        else -> "content://media/external/images/media/$virtualId"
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

                    // Blank Gallery (FAKE_EMPTY): block media reads unless user explicitly picked the URI
                    if (!isWrite && rule.mode == IsolationMode.FAKE_EMPTY && !userAllowedUris.containsKey(uriStr)) {
                        param.throwable = FileNotFoundException("Protected by IsoVault Blank Gallery (FAKE_EMPTY) mode")
                        return
                    }

                    val sandboxRoot = getOrCreateSandboxRoot(pkg)

                    // Find or resolve target sandbox file
                    var targetFile = virtualUriMap[uriStr]
                    if (targetFile == null) {
                        val idLong = uri.lastPathSegment?.toLongOrNull()
                        if (idLong != null) {
                            targetFile = virtualMediaMap[idLong]
                        }
                    }
                    if (targetFile == null && uri.scheme == "file") {
                        val p = uri.path
                        if (p != null) {
                            targetFile = if (shouldInterceptPath(pkg, p)) {
                                val rel = IsolationRuleManager.extractRelative(p)
                                IsolationRuleManager.resolveSafeChild(sandboxRoot, rel)
                            } else {
                                File(p)
                            }
                        }
                    }

                    if (isWrite) {
                        // SAVING MEDIA: Ensure file exists in canonical sandbox and return write descriptor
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
                        val rel = relativeToSandbox(sandboxRoot, targetFile)
                        try {
                            targetFile.parentFile?.mkdirs()
                            if (!targetFile.exists()) targetFile.createNewFile()
                            when (methodName) {
                                "openOutputStream" -> param.result = FileOutputStream(targetFile)
                                else -> {
                                    val pfd = ParcelFileDescriptor.open(
                                        targetFile,
                                        ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
                                    )
                                    param.result = if (methodName == "openFileDescriptor" || methodName == "openFile") pfd
                                    else AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
                                }
                            }
                        } catch (_: Throwable) {
                            // Android 16 FUSE fallback: open file descriptor from the exact same canonical path via Provider IPC
                            val pfd = openProviderPfd(pkg, rel, "rw")
                                ?: throw FileNotFoundException("Unable to open sandbox write stream for $rel")
                            when (methodName) {
                                "openOutputStream" -> param.result = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
                                "openFileDescriptor", "openFile" -> param.result = pfd
                                else -> param.result = AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
                            }
                        }
                        return
                    }

                    // READING MEDIA: If the file belongs to our canonical sandbox, return real descriptor (direct or via Provider IPC)
                    if (targetFile != null) {
                        val rel = relativeToSandbox(sandboxRoot, targetFile)
                        val openedDirect = try {
                            if (targetFile.exists() && targetFile.canRead()) {
                                when (methodName) {
                                    "openInputStream" -> param.result = FileInputStream(targetFile)
                                    "loadThumbnail" -> param.result = BitmapFactory.decodeFile(targetFile.absolutePath)
                                    else -> {
                                        val pfd = ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
                                        param.result = if (methodName == "openFileDescriptor" || methodName == "openFile") pfd
                                        else AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
                                    }
                                }
                                true
                            } else false
                        } catch (_: Throwable) {
                            false
                        }

                        if (openedDirect) return

                        val pfd = openProviderPfd(pkg, rel, "r")
                        if (pfd != null) {
                            when (methodName) {
                                "openInputStream" -> param.result = ParcelFileDescriptor.AutoCloseInputStream(pfd)
                                "loadThumbnail" -> {
                                    pfd.use { BitmapFactory.decodeFileDescriptor(it.fileDescriptor) }?.let { bmp ->
                                        param.result = bmp
                                    }
                                }
                                "openFileDescriptor", "openFile" -> param.result = pfd
                                else -> param.result = AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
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

        val rewriteToSandboxFile = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val i = param.args.indexOfFirst { it is Uri }
                if (i < 0) return
                val uri = param.args[i] as Uri
                val file = virtualUriMap[uri.toString()]
                    ?: uri.lastPathSegment?.toLongOrNull()?.let { virtualMediaMap[it] }
                if (file != null) {
                    if (file.exists() && file.canRead()) {
                        param.args[i] = Uri.fromFile(file)
                    } else {
                        val sandboxRoot = getOrCreateSandboxRoot(pkg)
                        val rel = relativeToSandbox(sandboxRoot, file)
                        param.args[i] = IsoVaultConfigProvider.buildSandboxFileUri(pkg, rel)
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
                val targetFile = virtualUriMap[uri.toString()]
                    ?: uri.lastPathSegment?.toLongOrNull()?.let { virtualMediaMap[it] }
                if (targetFile != null) {
                    val values = param.args.firstOrNull { it is ContentValues } as? ContentValues
                    val rawNewName = values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
                        ?: values?.getAsString("_display_name")
                    if (!rawNewName.isNullOrBlank()) {
                        val safeNewName = IsolationRuleManager.sanitizeFileName(rawNewName, targetFile.name)
                        if (safeNewName != targetFile.name) {
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val parentDir = targetFile.parentFile ?: sandboxRoot
                            val renamed = File(parentDir, safeNewName)
                            if (IsolationRuleManager.isPathInsideRoot(sandboxRoot, renamed)) {
                                val ok = if (targetFile.renameTo(renamed)) {
                                    true
                                } else {
                                    val fromRel = relativeToSandbox(sandboxRoot, targetFile)
                                    val toRel = relativeToSandbox(sandboxRoot, renamed)
                                    callProvider(
                                        IsoVaultConfigProvider.METHOD_RENAME_SANDBOX,
                                        pkg,
                                        Bundle().apply {
                                            putString("fromRel", fromRel)
                                            putString("toRel", toRel)
                                        }
                                    )?.getBoolean("ok", false) == true
                                }
                                if (ok) {
                                    val id = registerSandboxMedia(renamed)
                                    virtualMediaMap[id] = renamed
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
                val targetFile = virtualUriMap[uri.toString()]
                    ?: uri.lastPathSegment?.toLongOrNull()?.let { virtualMediaMap[it] }
                if (targetFile != null) {
                    val deletedDirect = try { targetFile.delete() } catch (_: Throwable) { false }
                    if (!deletedDirect) {
                        val sandboxRoot = getOrCreateSandboxRoot(pkg)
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
    }

    /**
     * LAYER 2: Snapchat & Local Gallery SQLiteSession CursorWindow Guard.
     * Clears CursorWindow when Snapchat queries its local SQLite cache for real phone photos.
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

                        if (lower.contains("camera_roll") ||
                            lower.contains("cameraroll") ||
                            lower.contains("local_media_reference") ||
                            (lower.contains("/storage/emulated/0/dcim") && !lower.contains(".hollowmount")) ||
                            (lower.contains("/storage/emulated/0/pictures") && !lower.contains(".hollowmount"))
                        ) {
                            isHandlingHook.set(true)
                            try {
                                val rule = resolveRuleForPackage(pkg)
                                if (!rule.isIsolated || rule.mode == IsolationMode.READ_ONLY) return
                                if (isGalleryWhitelisted(rule)) return

                                val window = param.args.firstOrNull { it is CursorWindow } as? CursorWindow
                                window?.clear()
                                param.result = 0
                                XposedBridge.log("[IsoVault] Cleared cached Camera Roll SQLite CursorWindow in $pkg")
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
     * The system pickers still open normally (they are not replaced); the hook only hints the
     * picker's start location to the sandbox. Whatever the user explicitly picks is recorded in
     * [userAllowedUris] so the app may read it, and a copy is stored in the sandbox.
     * In-app galleries run natively and are served from the sandbox by the MediaStore and File hooks.
     */
    private fun attachPickerInterceptorHooks(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String
    ) {
        val execStartActivityHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return

                val intent = param.args.firstOrNull { it is Intent } as? Intent ?: return
                if (!isExternalPickerIntent(intent, pkg)) return

                isHandlingHook.set(true)
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (!rule.isIsolated || rule.mode == IsolationMode.READ_ONLY) return
                    if (isGalleryWhitelisted(rule)) return

                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val picturesDir = File(sandboxRoot, "Pictures").apply { mkdirs() }
                    val initialUri = Uri.fromFile(picturesDir)
                    intent.putExtra("android.provider.extra.INITIAL_URI", initialUri)

                    XposedBridge.log("[IsoVault] Bound external picker in $pkg to sandbox: ${picturesDir.absolutePath}")
                } finally {
                    isHandlingHook.set(false)
                }
            }
        }

        try {
            XposedBridge.hookAllMethods(Instrumentation::class.java, "execStartActivity", execStartActivityHook)
        } catch (_: Throwable) {}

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

                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val picturesDir = File(sandboxRoot, "Pictures").apply { mkdirs() }
                            val initialUri = Uri.fromFile(picturesDir)
                            intent.putExtra("android.provider.extra.INITIAL_URI", initialUri)

                            XposedBridge.log("[IsoVault] Bound startActivityForResult picker in $pkg to sandbox: ${picturesDir.absolutePath}")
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
            userAllowedUris[key] = true            // allow immediately, before any copy
            if (activity == null) continue
            copyExecutor.execute {
                try {
                    val rule = resolveRuleForPackage(pkg)
                    if (rule.mode == IsolationMode.READ_ONLY) return@execute
                    val sandboxRoot = getOrCreateSandboxRoot(pkg)
                    val name = "picked_${System.nanoTime()}.${guessExtension(u)}"
                    val relDst = "Pictures/$name"
                    val dst = File(sandboxRoot, relDst)
                    val copiedDirect = try {
                        val dir = File(sandboxRoot, "Pictures").apply { mkdirs() }
                        val tmp = File(dir, "$name.part")
                        activity.contentResolver.openInputStream(u)?.use { i ->
                            FileOutputStream(tmp).use { o -> i.copyTo(o) }
                        }
                        tmp.renameTo(dst)
                    } catch (_: Throwable) {
                        false
                    }
                    val copiedViaProvider = if (!copiedDirect) {
                        try {
                            val pfd = openProviderPfd(pkg, relDst, "w")
                            if (pfd != null) {
                                activity.contentResolver.openInputStream(u)?.use { i ->
                                    ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { o -> i.copyTo(o) }
                                }
                                true
                            } else false
                        } catch (_: Throwable) {
                            false
                        }
                    } else true

                    if (copiedViaProvider) {
                        registerSandboxMedia(dst)
                        virtualUriMap[key] = dst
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


    /**
     * LAYER 4: Java File Redirection & Virtual Directory Listing.
     * Creates and lists files in the app's isolated sandbox so the app can create folders,
     * read/write files, and see its own directory structure seamlessly.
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
                                    param.args[0] = redirected.substringBeforeLast('/')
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
                                    param.args[0] = File(redirected.substringBeforeLast('/'))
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

        // 4. File.list() & File.list(FilenameFilter) -> lists isolated sandbox directory
        val listStringsHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val file = param.thisObject as? File ?: return
                val path = file.path
                if (shouldInterceptPath(pkg, path)) {
                    isHandlingHook.set(true)
                    try {
                        val rule = resolveRuleForPackage(pkg)
                        if (rule.isIsolated && !isWhitelisted(path, rule.whitelistedFolders)) {
                            val relative = IsolationRuleManager.extractRelative(path)
                            if (rule.mode == IsolationMode.FAKE_EMPTY && isMediaRelativeFolder(relative)) {
                                param.result = emptyArray<String>()
                                return
                            }
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val sandboxDir = IsolationRuleManager.resolveSafeChild(sandboxRoot, relative)
                            val directList = if (sandboxDir.exists() && sandboxDir.isDirectory && sandboxDir.canRead()) {
                                sandboxDir.list()
                            } else null
                            val rawNames = directList ?: callProvider(
                                IsoVaultConfigProvider.METHOD_LIST_SANDBOX,
                                pkg,
                                Bundle().apply { putString("rel", relative) }
                            )?.getStringArray("names") ?: emptyArray()

                            val filter = param.args.firstOrNull() as? FilenameFilter
                            param.result = if (filter != null) {
                                rawNames.filter { filter.accept(sandboxDir, it) }.toTypedArray()
                            } else {
                                rawNames
                            }
                        }
                    } finally {
                        isHandlingHook.set(false)
                    }
                }
            }
        }

        // 5. File.listFiles() -> lists isolated sandbox directory
        val listFilesHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val file = param.thisObject as? File ?: return
                val path = file.path
                if (shouldInterceptPath(pkg, path)) {
                    isHandlingHook.set(true)
                    try {
                        val rule = resolveRuleForPackage(pkg)
                        if (rule.isIsolated && !isWhitelisted(path, rule.whitelistedFolders)) {
                            val relative = IsolationRuleManager.extractRelative(path)
                            if (rule.mode == IsolationMode.FAKE_EMPTY && isMediaRelativeFolder(relative)) {
                                param.result = emptyArray<File>()
                                return
                            }
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val sandboxDir = IsolationRuleManager.resolveSafeChild(sandboxRoot, relative)
                            val directFiles = if (sandboxDir.exists() && sandboxDir.isDirectory && sandboxDir.canRead()) {
                                sandboxDir.listFiles()
                            } else null
                            val files = directFiles ?: run {
                                val names = callProvider(
                                    IsoVaultConfigProvider.METHOD_LIST_SANDBOX,
                                    pkg,
                                    Bundle().apply { putString("rel", relative) }
                                )?.getStringArray("names") ?: emptyArray()
                                names.map { File(sandboxDir, it) }.toTypedArray()
                            }
                            val fnFilter = param.args.firstOrNull() as? FilenameFilter
                            val fFilter = param.args.firstOrNull() as? FileFilter
                            param.result = when {
                                fnFilter != null -> files.filter { fnFilter.accept(sandboxDir, it.name) }.toTypedArray()
                                fFilter != null -> files.filter { fFilter.accept(it) }.toTypedArray()
                                else -> files
                            }
                        }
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

        // 6. File status & existence queries (exists, isDirectory, isFile, length, canRead, canWrite)
        val fileStatusHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val file = param.thisObject as? File ?: return
                val path = file.path
                if (shouldInterceptPath(pkg, path)) {
                    isHandlingHook.set(true)
                    try {
                        val rule = resolveRuleForPackage(pkg)
                        if (rule.isIsolated && !isWhitelisted(path, rule.whitelistedFolders)) {
                            val relative = IsolationRuleManager.extractRelative(path)
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            val sandboxFile = IsolationRuleManager.resolveSafeChild(sandboxRoot, relative)
                            if (param.method.name == "canWrite" && rule.mode == IsolationMode.READ_ONLY) {
                                param.result = false
                                return
                            }
                            if (sandboxFile.exists()) {
                                when (param.method.name) {
                                    "exists" -> param.result = true
                                    "isDirectory" -> param.result = sandboxFile.isDirectory
                                    "isFile" -> param.result = sandboxFile.isFile
                                    "length" -> param.result = sandboxFile.length()
                                    "canRead" -> param.result = sandboxFile.canRead()
                                    "canWrite" -> param.result = canWriteOrCreate(sandboxFile)
                                }
                            } else {
                                val stat = callProvider(
                                    IsoVaultConfigProvider.METHOD_STAT_SANDBOX,
                                    pkg,
                                    Bundle().apply { putString("rel", relative) }
                                )
                                if (stat != null) {
                                    when (param.method.name) {
                                        "exists" -> param.result = stat.getBoolean("exists", false)
                                        "isDirectory" -> param.result = stat.getBoolean("isDirectory", false)
                                        "isFile" -> param.result = stat.getBoolean("isFile", false)
                                        "length" -> param.result = stat.getLong("length", 0L)
                                        "canRead" -> param.result = stat.getBoolean("canRead", false)
                                        "canWrite" -> param.result = stat.getBoolean("canWrite", false)
                                    }
                                }
                            }
                        }
                    } finally {
                        isHandlingHook.set(false)
                    }
                }
            }
        }

        try {
            for (m in listOf("exists", "isDirectory", "isFile", "length", "canRead", "canWrite")) {
                XposedHelpers.findAndHookMethod(File::class.java, m, fileStatusHook)
            }
        } catch (_: Throwable) {}

        // 6b. Enforce View Only (READ_ONLY) on File mutation methods
        val fileMutationHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val file = param.thisObject as? File ?: return
                val path = file.path
                val isInsideOrIntercepted = shouldInterceptPath(pkg, path) ||
                    path.startsWith(IsolationRuleManager.CANONICAL_BASE_PATH)
                if (isInsideOrIntercepted) {
                    isHandlingHook.set(true)
                    try {
                        val rule = resolveRuleForPackage(pkg)
                        if (rule.isIsolated && rule.mode == IsolationMode.READ_ONLY) {
                            param.result = false
                        }
                    } finally {
                        isHandlingHook.set(false)
                    }
                }
            }
        }
        try {
            for (m in listOf("createNewFile", "mkdir", "mkdirs", "delete")) {
                XposedHelpers.findAndHookMethod(File::class.java, m, fileMutationHook)
            }
            XposedHelpers.findAndHookMethod(File::class.java, "renameTo", File::class.java, fileMutationHook)
        } catch (_: Throwable) {}

        // 7. BitmapFactory.decodeFile
        try {
            XposedBridge.hookAllMethods(
                BitmapFactory::class.java,
                "decodeFile",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        val path = param.args.firstOrNull() as? String ?: return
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
    }

    /**
     * LAYER 5: Low-Level OS & libcore.io Bridge Hooks + StatFs guard.
     */
    private fun attachLowLevelOsHooks(
        lpparam: XC_LoadPackage.LoadPackageParam,
        pkg: String,
        initialRule: IsolationRuleManager.AppRule
    ) {
        val osPathRedirectHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isHandlingHook.get() == true) return
                val path = param.args.firstOrNull() as? String ?: return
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

        try {
            val ioBridgeClass = XposedHelpers.findClass("libcore.io.IoBridge", null)
            XposedBridge.hookAllMethods(ioBridgeClass, "open", osPathRedirectHook)
        } catch (_: Throwable) {}

        try {
            val blockGuardOsClass = XposedHelpers.findClass("libcore.io.BlockGuardOs", null)
            for (method in listOf("open", "stat", "lstat", "access", "opendir", "mkdir", "remove", "rename")) {
                XposedBridge.hookAllMethods(blockGuardOsClass, method, osPathRedirectHook)
            }
        } catch (_: Throwable) {}

        // Ensure StatFs never fails on redirected or not-yet-created sandbox directories (prevents WhatsApp "Free up space" / "Storage unavailable" errors)
        try {
            XposedHelpers.findAndHookConstructor(
                StatFs::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isHandlingHook.get() == true) return
                        val rawPath = param.args.firstOrNull() as? String ?: return
                        isHandlingHook.set(true)
                        try {
                            val targetPath = if (shouldInterceptPath(pkg, rawPath)) {
                                redirectPathForApp(pkg, rawPath, initialRule)
                            } else {
                                rawPath
                            }
                            val f = File(targetPath)
                            if (!f.exists()) {
                                try { f.mkdirs() } catch (_: Throwable) {}
                            }
                            param.args[0] = if (f.exists()) f.absolutePath else "/storage/emulated/0"
                        } finally {
                            isHandlingHook.set(false)
                        }
                    }
                }
            )
        } catch (_: Throwable) {}
    }

    /**
     * Environment external storage getters & state redirection.
     * Hooks getExternalStorageState() / getExternalStorageState(File) so WhatsApp and Snapchat
     * always see MEDIA_MOUNTED ("mounted") instead of MEDIA_UNKNOWN when checking redirected paths.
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
                        isHandlingHook.set(true)
                        try {
                            val sandboxRoot = getOrCreateSandboxRoot(pkg)
                            param.result = sandboxRoot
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
                        val type = param.args[0] as? String ?: "Files"
                        if (isVolumeMounted()) return
                        isHandlingHook.set(true)
                        try {
                            val rule = resolveRuleForPackage(pkg)
                            if (isWhitelisted(type, rule.whitelistedFolders)) return
                            val cleanType = IsolationRuleManager.sanitizeRelative(type).ifEmpty { "Files" }
                            val sandboxSubDir = IsolationRuleManager.resolveSafeChild(getOrCreateSandboxRoot(pkg), cleanType)
                            try { sandboxSubDir.mkdirs() } catch (_: Throwable) {}
                            param.result = sandboxSubDir
                        } finally {
                            isHandlingHook.set(false)
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        // Always report external storage as MEDIA_MOUNTED so WhatsApp & Snapchat never complain about unmounted SD card
        val mountedStateHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                param.result = Environment.MEDIA_MOUNTED
            }
        }
        try {
            XposedBridge.hookAllMethods(Environment::class.java, "getExternalStorageState", mountedStateHook)
            XposedBridge.hookAllMethods(Environment::class.java, "getStorageState", mountedStateHook)
        } catch (_: Throwable) {}

        val emulatedTrueHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                param.result = true
            }
        }
        val removableFalseHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                param.result = false
            }
        }
        try {
            XposedBridge.hookAllMethods(Environment::class.java, "isExternalStorageEmulated", emulatedTrueHook)
            XposedBridge.hookAllMethods(Environment::class.java, "isExternalStorageRemovable", removableFalseHook)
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

    /** A missing file is writable when the nearest existing ancestor is. */
    private fun canWriteOrCreate(file: File): Boolean {
        var node: File? = file
        while (node != null && !node.exists()) node = node.parentFile
        return node?.canWrite() ?: false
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
     * Always resolves to the single canonical physical location shared with Hollow Mount Manager
     * (`/storage/emulated/0/Download/HollowMount/Hollow_Drive` or `.../Drives/<pkg>`).
     * Never falls back to `/data/user/0/<pkg>/files/...`, eliminating split-brain storage on Android 16.
     */
    private fun getOrCreateSandboxRoot(pkg: String): File {
        val rule = try { resolveRuleForPackage(pkg) } catch (_: Throwable) { null }
        val mode = rule?.mode ?: IsolationMode.SHARED_WORKSPACE
        val rootDir = IsolationRuleManager.getCanonicalDriveRoot(pkg, mode)
        return IsolationRuleManager.initializeDriveStructure(rootDir, pkg)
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

        if (rule.blockRootPollution && IsolationRuleManager.isRootPollution(norm)) {
            return "/dev/null"
        }

        val relative = IsolationRuleManager.extractRelative(norm)
        val sandboxRoot = getOrCreateSandboxRoot(pkg)
        val targetFile = try {
            IsolationRuleManager.resolveSafeChild(sandboxRoot, relative)
        } catch (_: SecurityException) {
            return "/dev/null"
        }
        if (rule.mode != IsolationMode.READ_ONLY) {
            try { targetFile.parentFile?.mkdirs() } catch (_: Throwable) {}
        }

        return targetFile.absolutePath
    }
}
