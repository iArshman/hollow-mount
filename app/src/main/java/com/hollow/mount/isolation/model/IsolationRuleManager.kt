package com.hollow.mount.isolation.model

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import com.hollow.mount.IsoVaultApp
import java.io.File

/**
 * Central single-source-of-truth for storage isolation rules, canonical drive locations,
 * custom Hollow Mount folder naming, and path canonicalization / traversal guards.
 *
 * All components (FileManagerViewModel, IsoVaultConfigProvider, StorageIsolationHook) resolve
 * drive paths exclusively through this object so that the Manager and all hooked apps always
 * read and write from the exact same physical location on Android 10–16.
 */
object IsolationRuleManager {

    const val MODULE_PKG = "com.hollow.mount"
    const val MANAGER_PKG = "com.hollow.mount"
    const val PREFS_NAME = "isovault_rules"
    const val KEY_BASE_FOLDER_NAME = "custom_base_folder_name"
    const val KEY_ENCRYPTED_VAULT_ENABLED = "encrypted_vault_enabled"
    const val KEY_ENCRYPTED_VAULT_LOCKED = "encrypted_vault_locked"
    const val ENCRYPTED_MOUNT_MARKER = ".hollow_encrypted_mounted"
    const val DEFAULT_BASE_FOLDER_NAME = ".HollowMount"

    @Volatile
    private var activeBaseFolderName: String = DEFAULT_BASE_FOLDER_NAME

    /**
     * Unified canonical storage root in `/data/local/<activeBaseFolderName>`.
     * - Outside `/storage/emulated/0` so isolated files are never displayed in User 0's storage.
     * - Outside `/data/user/0/com.hollow.mount` so uninstalling Hollow Mount never deletes user data.
     */
    val CANONICAL_BASE_PATH: String
        get() = "/data/local/$activeBaseFolderName"

    val HOLLOW_DRIVE_PATH: String
        get() = "$CANONICAL_BASE_PATH/Hollow_Drive"

    val SEPARATE_DRIVES_BASE_PATH: String
        get() = "$CANONICAL_BASE_PATH/Drives"

    // Legacy locations preserved for idempotent path extraction
    const val LEGACY_ANDROID_DATA_BASE_PATH = "/storage/emulated/0/Android/data/com.hollow.mount/files/.HollowMount"
    const val LEGACY_DOWNLOAD_DOT_BASE_PATH = "/storage/emulated/0/Download/.HollowMount"
    const val LEGACY_DOWNLOAD_BASE_PATH = "/storage/emulated/0/Download/HollowMount"
    const val LEGACY_INTERNAL_BASE_PATH = "/data/user/0/com.hollow.mount/files/HollowMount"
    const val LEGACY_DOT_BASE_PATH = "/storage/emulated/0/.HollowMount"
    const val LEGACY_DOT_DRIVE_PATH = "$LEGACY_DOT_BASE_PATH/Hollow_Drive"
    const val LEGACY_DOT_SEPARATE_PATH = "$LEGACY_DOT_BASE_PATH/Drives"

    private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private val initializedDriveKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    val STANDARD_TOP_LEVEL_DIRS = setOf(
        "android", "dcim", "pictures", "movies", "music", "download", "downloads",
        "documents", "alarms", "audiobooks", "notifications", "podcasts", "ringtones", "recordings"
    )

    private val NON_GALLERY_DIR_NAMES = setOf(
        "sent",
        "private",
        "voice notes",
        "whatsapp voice notes",
        "whatsapp business voice notes",
        "stickers",
        "whatsapp stickers",
        "whatsapp business stickers",
        "backups",
        "databases",
        "cache",
        "code_cache",
        "shared_prefs",
        "no_backup",
        "thumbnails",
        ".thumbnails",
        ".shared",
        ".statuses",
        ".thumbs",
        ".trash",
        ".stickerthumbs"
    )

    data class AppRule(
        val packageName: String,
        val isIsolated: Boolean,
        val mode: IsolationMode,
        val blockRootPollution: Boolean,
        val whitelistedFolders: Set<String>
    )

    fun sanitizeFolderName(rawName: String?): String {
        val cleaned = (rawName ?: "")
            .replace("\\", "_")
            .replace("/", "_")
            .replace("\u0000", "")
            .trim()
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
            return DEFAULT_BASE_FOLDER_NAME
        }
        if (cleaned.lowercase() in STANDARD_TOP_LEVEL_DIRS) {
            return ".$cleaned"
        }
        return cleaned
    }

    fun getActiveBaseFolderName(context: Context? = null): String {
        if (context != null) {
            try {
                val stored = getReadableSharedPrefs(context).getString(KEY_BASE_FOLDER_NAME, null)
                if (!stored.isNullOrBlank()) {
                    activeBaseFolderName = sanitizeFolderName(stored)
                }
            } catch (_: Throwable) {}
        }
        return activeBaseFolderName
    }

    fun updateActiveBaseFolderNameInMemory(folderName: String?) {
        if (!folderName.isNullOrBlank()) {
            val clean = sanitizeFolderName(folderName)
            if (clean != activeBaseFolderName) {
                activeBaseFolderName = clean
                initializedDriveKeys.clear()
            }
        }
    }

    /**
     * Renames the Hollow Mount base folder in `/data/local/<newFolderName>`.
     */
    fun setCustomBaseFolderName(context: Context, newFolderName: String): String {
        val cleanNew = sanitizeFolderName(newFolderName)
        val oldName = getActiveBaseFolderName(context)
        activeBaseFolderName = cleanNew
        initializedDriveKeys.clear()
        try {
            getReadableSharedPrefs(context).edit()
                .putString(KEY_BASE_FOLDER_NAME, cleanNew)
                .commit()
            ensureWorldReadable(context)
        } catch (_: Throwable) {}

        com.hollow.mount.isolation.mount.RootStorageShield.renameVaultFolderBlocking(oldName, cleanNew)

        val newRoot = File(CANONICAL_BASE_PATH)
        val newHollowDrive = File(HOLLOW_DRIVE_PATH)
        initializeDriveStructure(newHollowDrive)
        makeWorldAccessibleInVault(newHollowDrive, newRoot)
        return cleanNew
    }

    /**
     * Publishes live encrypted container enabled/locked flags into world-readable `isovault_rules`
     * so hooked apps (`XSharedPreferences`) immediately see lock transitions and trigger
     * auto-unlock or empty-vault enforcement.
     */
    fun setEncryptedVaultLockState(context: Context, enabled: Boolean, locked: Boolean) {
        try {
            getReadableSharedPrefs(context).edit()
                .putBoolean(KEY_ENCRYPTED_VAULT_ENABLED, enabled)
                .putBoolean(KEY_ENCRYPTED_VAULT_LOCKED, locked)
                .commit()
            ensureWorldReadable(context)
        } catch (_: Throwable) {}
    }

    fun isValidPackageName(pkg: String): Boolean =
        pkg.isNotEmpty() && pkg.length <= 255 && PACKAGE_REGEX.matches(pkg)

    fun sanitizePackageName(pkg: String): String {
        val trimmed = pkg.trim()
        return if (isValidPackageName(trimmed)) trimmed else trimmed.replace(Regex("[^A-Za-z0-9._]"), "_").trim('.')
    }

    /**
     * Returns true if [dir] should be skipped when scanning a sandbox drive for Gallery / MediaStore items.
     */
    fun shouldSkipMediaScanDirectory(dir: File, driveRoot: File): Boolean {
        if (dir.absolutePath == driveRoot.absolutePath) return false
        val name = dir.name.trim()
        if (name.isEmpty()) return false
        if (name.startsWith(".")) return true
        if (name.lowercase() in NON_GALLERY_DIR_NAMES) return true
        val rel = try {
            dir.relativeTo(driveRoot).path.replace("\\", "/").trim('/')
        } catch (_: Throwable) {
            extractRelative(dir.absolutePath).trim('/')
        }
        if (rel.equals("Android/data", ignoreCase = true) ||
            rel.startsWith("Android/data/", ignoreCase = true) ||
            rel.equals("Android/obb", ignoreCase = true) ||
            rel.startsWith("Android/obb/", ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    /**
     * Returns true if [file] is a user-visible gallery media file inside [driveRoot].
     */
    fun shouldIncludeMediaFile(file: File, driveRoot: File): Boolean {
        if (!file.isFile || file.name.startsWith(".") || file.length() <= 0L) return false
        val rel = try {
            file.relativeTo(driveRoot).path.replace("\\", "/")
        } catch (_: Throwable) {
            extractRelative(file.absolutePath)
        }
        if (rel.startsWith("Android/data/", ignoreCase = true) ||
            rel.startsWith("Android/obb/", ignoreCase = true)
        ) {
            return false
        }
        val segments = rel.split('/')
        for (i in 0 until segments.size - 1) {
            val seg = segments[i].trim()
            if (seg.isEmpty()) continue
            if (seg.startsWith(".")) return false
            if (seg.lowercase() in NON_GALLERY_DIR_NAMES) return false
        }
        return true
    }

    /**
     * Returns the single canonical physical directory for [pkg] and [mode].
     * Both Hollow Mount's File Manager and all hooked target apps use this exact same path.
     */
    fun getCanonicalDriveRoot(pkg: String, mode: IsolationMode): File {
        return when (mode) {
            IsolationMode.SHARED_WORKSPACE,
            IsolationMode.READ_ONLY,
            IsolationMode.FAKE_EMPTY -> File(HOLLOW_DRIVE_PATH)
            IsolationMode.SANDBOX_REDIRECT -> File(SEPARATE_DRIVES_BASE_PATH, sanitizePackageName(pkg))
        }
    }

    /**
     * Returns the target app's drive root. Unified with [getCanonicalDriveRoot] so there is
     * never a split-brain between the Manager's File Manager and the hooked app process.
     */
    fun getAppProcessDriveRoot(pkg: String, mode: IsolationMode): File {
        return getCanonicalDriveRoot(pkg, mode)
    }

    /**
     * Ensures newly created files and parent directories inside the vault have
     * `0666`/`0777` permissions so Hollow Mount and isolated apps can read/write
     * them immediately without waiting for a root `chmod` pass.
     */
    @SuppressLint("SetWorldReadable", "SetWorldWritable")
    fun makeWorldAccessibleInVault(target: File, rootDir: File = File(CANONICAL_BASE_PATH)) {
        try {
            var cur: File? = target
            val rootPath = rootDir.absolutePath
            var depth = 0
            while (cur != null && depth < 10) {
                if (cur.exists()) {
                    cur.setReadable(true, false)
                    cur.setWritable(true, false)
                    if (cur.isDirectory) {
                        cur.setExecutable(true, false)
                    }
                }
                if (cur.absolutePath == rootPath) break
                cur = cur.parentFile
                depth++
            }
        } catch (_: Throwable) {}
    }

    private fun ensureNoMedia(dir: File) {
        try {
            val nm = File(dir, ".nomedia")
            if (!nm.exists()) {
                nm.createNewFile()
                nm.setReadable(true, false)
                nm.setWritable(true, false)
            }
        } catch (_: Throwable) {}
    }

    fun clearInitializedCache() {
        initializedDriveKeys.clear()
    }

    /**
     * Step-by-step directory creation inside `/data/local/<folderName>` that uses single-level
     * [File.mkdir] on each segment instead of [File.mkdirs].
     *
     * On Android 10–16, `java.io.File.mkdirs()` calls `getCanonicalFile()` whenever more than one
     * directory level is missing. Because Bionic's `realpath()` calls `lstat("/data")` and
     * `lstat("/data/local")`, SELinux denies it with `EACCES` for `untrusted_app`, causing
     * `File.mkdirs()` to catch `IOException` and return `false` without creating any directories.
     * Creating each segment top-down with single-level `mkdir()` bypasses `getCanonicalFile()` completely.
     */
    @SuppressLint("SetWorldReadable", "SetWorldWritable")
    fun mkdirsInVault(targetDir: File, rootDir: File = File(CANONICAL_BASE_PATH)): Boolean {
        try {
            val normTarget = normalizeLexicalAbsolutePath(targetDir.absolutePath).trimEnd('/')
            val normBase = normalizeLexicalAbsolutePath(CANONICAL_BASE_PATH).trimEnd('/')
            val normRoot = normalizeLexicalAbsolutePath(rootDir.absolutePath).trimEnd('/')

            val anchorPath = when {
                normTarget == normRoot || normTarget.startsWith("$normRoot/") -> normRoot
                normTarget == normBase || normTarget.startsWith("$normBase/") -> normBase
                else -> return targetDir.mkdirs()
            }

            val anchorFile = File(anchorPath)
            if (!anchorFile.exists()) {
                val baseFile = File(normBase)
                if (!baseFile.exists()) {
                    try { baseFile.mkdir() } catch (_: Throwable) {}
                }
                if (anchorPath != normBase && anchorPath.startsWith("$normBase/")) {
                    val relAnchor = anchorPath.removePrefix("$normBase/")
                    var curAnchor = baseFile
                    for (seg in relAnchor.split('/')) {
                        if (seg.isEmpty()) continue
                        curAnchor = File(curAnchor, seg)
                        if (!curAnchor.exists()) {
                            try { curAnchor.mkdir() } catch (_: Throwable) {}
                        }
                        try {
                            curAnchor.setReadable(true, false)
                            curAnchor.setWritable(true, false)
                            curAnchor.setExecutable(true, false)
                        } catch (_: Throwable) {}
                    }
                }
            }

            if (normTarget == anchorPath) {
                return anchorFile.exists() && anchorFile.isDirectory
            }

            val rel = normTarget.removePrefix("$anchorPath/")
            var cur = anchorFile
            for (seg in rel.split('/')) {
                if (seg.isEmpty()) continue
                cur = File(cur, seg)
                if (!cur.exists()) {
                    try { cur.mkdir() } catch (_: Throwable) {}
                }
                if (cur.exists()) {
                    try {
                        cur.setReadable(true, false)
                        cur.setWritable(true, false)
                        cur.setExecutable(true, false)
                    } catch (_: Throwable) {}
                }
            }
            return cur.exists() && cur.isDirectory
        } catch (_: Throwable) {
            return false
        }
    }

    /**
     * Initializes [driveRoot] and `.nomedia` markers without pre-creating clutter subfolders.
     * Subfolders are created on demand when an enabled app or the user writes to them.
     */
    @SuppressLint("SetWorldReadable", "SetWorldWritable")
    fun initializeDriveStructure(driveRoot: File, @Suppress("UNUSED_PARAMETER") pkg: String? = null): File {
        val cacheKey = driveRoot.absolutePath
        if (initializedDriveKeys.contains(cacheKey) && driveRoot.exists() && driveRoot.canWrite()) {
            return driveRoot
        }
        try {
            val baseDir = File(CANONICAL_BASE_PATH)
            if (!baseDir.exists()) mkdirsInVault(baseDir, baseDir)
            baseDir.setExecutable(true, false)
            ensureNoMedia(baseDir)

            if (!driveRoot.exists()) mkdirsInVault(driveRoot, baseDir)
            makeWorldAccessibleInVault(driveRoot, driveRoot)
            ensureNoMedia(driveRoot)

            if (driveRoot.exists()) {
                initializedDriveKeys.add(cacheKey)
            }
        } catch (_: Throwable) {
        }
        return driveRoot
    }

    @SuppressLint("WorldReadableFiles")
    @Suppress("DEPRECATION")
    fun isXSharedPrefsHooked(context: Context): Boolean {
        // On Android < 7.0 (API 24) MODE_WORLD_READABLE does not throw SecurityException, and
        // under Robolectric/JVM shadows it also succeeds without LSPosed. Reject both.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) return false
        if ("robolectric".equals(android.os.Build.FINGERPRINT, ignoreCase = true)) return false

        val prefs = try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE)
        } catch (_: Throwable) {
            return false
        }

        // On real LSPosed (`xposedsharedprefs="true"`), LSPosed hooks ContextImpl and redirects
        // MODE_WORLD_READABLE preferences into `/data/misc/<random>/prefs/<pkg>/`.
        // If we can inspect `mFile` via reflection and it points to standard `/data/user/` or
        // `/data/data/`, then a custom ROM or test harness merely relaxed `checkMode()` without LSPosed.
        return try {
            val fileField = prefs.javaClass.getDeclaredField("mFile")
            fileField.isAccessible = true
            val backingFile = fileField.get(prefs) as? File
            val path = backingFile?.absolutePath ?: ""
            when {
                path.startsWith("/data/misc/") -> true
                path.startsWith("/data/user/") || path.startsWith("/data/data/") -> false
                else -> path.isNotEmpty()
            }
        } catch (_: Throwable) {
            // Reflection may be blocked by Android's hidden API policy on API 28+; on real Android 7+
            // devices, reaching past `getSharedPreferences(..., MODE_WORLD_READABLE)` without
            // `SecurityException` proves ContextImpl.checkMode() was hooked by LSPosed.
            true
        }
    }

    @SuppressLint("WorldReadableFiles")
    @Suppress("DEPRECATION")
    fun getReadableSharedPrefs(context: Context): SharedPreferences {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE)
        } catch (_: Throwable) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    @SuppressLint("SetWorldReadable")
    fun ensureWorldReadable(context: Context) {
        try {
            val dataDir = context.dataDir ?: File(context.applicationInfo.dataDir)
            dataDir.setExecutable(true, false)
            dataDir.setReadable(true, false)
            val filesDir = context.filesDir
            if (filesDir != null && filesDir.exists()) {
                filesDir.setExecutable(true, false)
            }
            val prefsDir = File(dataDir, "shared_prefs")
            if (prefsDir.exists()) {
                prefsDir.setExecutable(true, false)
                prefsDir.setReadable(true, false)
                val prefsFile = File(prefsDir, "$PREFS_NAME.xml")
                if (prefsFile.exists()) {
                    prefsFile.setReadable(true, false)
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun updateRule(
        packageName: String,
        mode: IsolationMode,
        blockRootPollution: Boolean = true,
        whitelistedFolders: Set<String> = emptySet(),
        triggerMount: Boolean = true
    ) {
        val cleanWhitelist = whitelistedFolders.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        publish(
            pkg = packageName,
            isolated = true,
            mode = mode,
            blockRootPollution = blockRootPollution,
            whitelist = cleanWhitelist.joinToString(",")
        )
        if (triggerMount) {
            com.hollow.mount.isolation.mount.RootStorageShield.ensurePackageMountedAsync(packageName)
        }
    }

    fun disableRule(
        packageName: String,
        mode: IsolationMode,
        blockRootPollution: Boolean,
        whitelistedFolders: Set<String>
    ) {
        publish(
            pkg = packageName,
            isolated = false,
            mode = mode,
            blockRootPollution = blockRootPollution,
            whitelist = whitelistedFolders.joinToString(",")
        )
        com.hollow.mount.isolation.mount.RootStorageShield.invalidatePackage(packageName)
    }

    private fun publish(
        pkg: String,
        isolated: Boolean,
        mode: IsolationMode,
        blockRootPollution: Boolean,
        whitelist: String
    ) {
        val app = IsoVaultApp.instanceOrNull() ?: return
        try {
            getReadableSharedPrefs(app).edit()
                .putBoolean("${pkg}_configured", true)
                .putBoolean("${pkg}_isolated", isolated)
                .putBoolean("${pkg}_explicitly_disabled", !isolated)
                .putString("${pkg}_mode", mode.name)
                .putBoolean("${pkg}_pollution", blockRootPollution)
                .putString("${pkg}_whitelist", whitelist)
                .remove("${pkg}_media_bridge_only")
                .remove("${pkg}_picker_allow")
                .commit()
            ensureWorldReadable(app)
        } catch (_: Throwable) {
        }
    }

    /**
     * True if [path] is inside any active or legacy Hollow Mount vault directory.
     */
    fun isVaultPath(path: String): Boolean {
        val norm = path.replace("\\", "/").trimEnd('/')
        if (norm.startsWith("/data/user/") ||
            norm.startsWith("/data/user_de/") ||
            (norm.startsWith("/data/data/") && !norm.startsWith("/data/data/com.hollow.mount/files/HollowMount"))
        ) {
            return false
        }
        val activeBase = CANONICAL_BASE_PATH.trimEnd('/')
        val customStorageBase = "/storage/emulated/0/$activeBaseFolderName"
        val customDownloadBase = "/storage/emulated/0/Download/$activeBaseFolderName"
        return norm == activeBase ||
            norm.startsWith("$activeBase/") ||
            norm == customStorageBase ||
            norm.startsWith("$customStorageBase/") ||
            norm == customDownloadBase ||
            norm.startsWith("$customDownloadBase/") ||
            norm.startsWith("/data/local/.HollowMount") ||
            norm.startsWith("/data/local/.hollow_mount") ||
            norm.contains("/.HollowMount/") ||
            norm.endsWith("/.HollowMount") ||
            norm.contains("/.hollow_mount/") ||
            norm.endsWith("/.hollow_mount") ||
            norm.startsWith(LEGACY_ANDROID_DATA_BASE_PATH) ||
            norm.startsWith(LEGACY_INTERNAL_BASE_PATH) ||
            norm.startsWith("/data/data/com.hollow.mount/files/HollowMount") ||
            norm.startsWith(LEGACY_DOWNLOAD_BASE_PATH) ||
            norm.startsWith(LEGACY_DOWNLOAD_DOT_BASE_PATH) ||
            norm.startsWith(LEGACY_DOT_BASE_PATH)
    }

    /**
     * True when a relative external-storage path points to Play Store `Android/obb` expansion packs
     * (read-only game assets that stay on real storage). App `Android/data` (`files` & `cache`)
     * IS redirected into the isolated Hollow Drive so mounted apps never leak cache or data onto
     * real phone storage.
     */
    fun isAppPrivateExternalRelative(rel: String): Boolean {
        val clean = rel.trim('/')
        return clean.equals("Android/obb", ignoreCase = true) ||
            clean.startsWith("Android/obb/", ignoreCase = true)
    }

    /**
     * If an app constructs `File(Environment.getExternalStorageDirectory(), "Android/obb/<pkg>/...")`
     * after `getExternalStorageDirectory()` was redirected to the vault root, this helper restores
     * the real `/storage/emulated/0/Android/obb/...` path so installed Play Store OBB game assets
     * remain accessible. `Android/data/<pkg>` is intentionally kept inside the vault.
     */
    fun restoreAppPrivateExternalPathIfNeeded(path: String): String? {
        val norm = path.replace("\\", "/").trimEnd('/')
        if (!isVaultPath(norm)) return null
        val rel = extractRelative(norm)
        if (isAppPrivateExternalRelative(rel)) {
            return "/storage/emulated/0/$rel"
        }
        return null
    }

    /**
     * Detects known tracker/SDK clutter folders OR hidden dot-folders created directly at the
     * root of external storage.
     */
    fun isRootPollution(path: String): Boolean {
        val patterns = listOf(
            "/.tencent", "/.baidu", "/.pdd", "/.snssdk", "/.amap", "/.alipay",
            "/tencent/", "/baidu/", "/.UTSystemConfig", "/.DataStorage"
        )
        if (patterns.any { path.contains(it, ignoreCase = true) }) return true

        val rel = extractRelative(path)
        if (rel.isEmpty()) return false
        val firstSegment = rel.substringBefore('/')
        if (firstSegment.startsWith(".") &&
            firstSegment != ".nomedia" &&
            !firstSegment.equals(".HollowMount", ignoreCase = true) &&
            !firstSegment.equals(activeBaseFolderName, ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    /**
     * True if [path] is an external storage path that should be intercepted and redirected
     * into the app's virtual drive (including `/storage/emulated/0/Android/data/<pkg>/cache`
     * and `files`). Never intercepts paths already inside HollowMount's canonical root or
     * Play Store `/Android/obb` expansion directories.
     */
    fun shouldInterceptExternalPath(pkg: String, path: String): Boolean {
        val rawNorm = path.replace("\\", "/").trimEnd('/')
        val norm = if (rawNorm.contains("/../") || rawNorm.endsWith("/..")) {
            normalizeLexicalAbsolutePath(rawNorm).trimEnd('/')
        } else {
            rawNorm
        }
        if (!norm.startsWith("/storage/emulated/0") &&
            !norm.startsWith("/sdcard") &&
            !norm.startsWith("/mnt/sdcard") &&
            !norm.startsWith("/storage/self/primary")
        ) {
            return false
        }
        if (isVaultPath(norm) ||
            norm.contains("/IsoVault_Sandbox") ||
            norm.contains("/hollow_drive") ||
            norm.contains("/hollow_drives") ||
            norm.contains("/Hollow_Workspace") ||
            norm.contains("/Hollow_Drives")
        ) {
            return false
        }
        val rel = extractRelative(norm)
        if (rel.equals("Android", ignoreCase = true) ||
            isAppPrivateExternalRelative(rel) ||
            (pkg.isNotBlank() && norm.contains("/Android/obb/$pkg"))
        ) {
            return false
        }
        return true
    }

    fun extractRelative(path: String): String {
        val norm = path.replace("\\", "/")

        // 0. Handle any path inside `/<activeBaseFolderName>/`, `/.HollowMount/`, or `/.hollow_mount/`
        val markers = LinkedHashSet<String>().apply {
            add("/$activeBaseFolderName/")
            add("/.HollowMount/")
            add("/.hollow_mount/")
        }
        for (marker in markers) {
            val idx = norm.indexOf(marker)
            if (idx >= 0) {
                val afterMarker = norm.substring(idx + marker.length)
                for (directSub in listOf("Hollow_Drive/", "Separate_Drive/", "Encrypted_Drive/")) {
                    if (afterMarker.startsWith(directSub)) {
                        return sanitizeRelative(afterMarker.removePrefix(directSub))
                    }
                    if (afterMarker == directSub.trimEnd('/')) return ""
                }
                for (perAppSub in listOf("Drives/", "EncryptedDrives/", "Encrypted/")) {
                    if (afterMarker.startsWith(perAppSub)) {
                        val afterBase = afterMarker.removePrefix(perAppSub)
                        val slashIdx = afterBase.indexOf('/')
                        return if (slashIdx >= 0) {
                            sanitizeRelative(afterBase.substring(slashIdx + 1))
                        } else {
                            ""
                        }
                    }
                }
            }
        }

        // 1. If the path is already inside a canonical or legacy HollowMount drive root,
        //    strip the drive root prefix so extractRelative is 100% idempotent.
        val sharedPrefixes = listOf(
            "$HOLLOW_DRIVE_PATH/",
            "$LEGACY_ANDROID_DATA_BASE_PATH/Hollow_Drive/",
            "$LEGACY_DOWNLOAD_DOT_BASE_PATH/Hollow_Drive/",
            "$LEGACY_INTERNAL_BASE_PATH/Hollow_Drive/",
            "/data/data/com.hollow.mount/files/HollowMount/Hollow_Drive/",
            "$LEGACY_DOWNLOAD_BASE_PATH/Hollow_Drive/",
            "$LEGACY_DOT_BASE_PATH/Hollow_Drive/"
        )
        for (sp in sharedPrefixes) {
            if (norm.startsWith(sp)) return sanitizeRelative(norm.removePrefix(sp))
            if (norm == sp.trimEnd('/')) return ""
        }

        val perAppBases = listOf(
            "$SEPARATE_DRIVES_BASE_PATH/",
            "$LEGACY_ANDROID_DATA_BASE_PATH/Drives/",
            "$LEGACY_DOWNLOAD_DOT_BASE_PATH/Drives/",
            "$LEGACY_DOWNLOAD_DOT_BASE_PATH/EncryptedDrives/",
            "$LEGACY_INTERNAL_BASE_PATH/Drives/",
            "$LEGACY_INTERNAL_BASE_PATH/EncryptedDrives/",
            "$LEGACY_INTERNAL_BASE_PATH/Encrypted/",
            "/data/data/com.hollow.mount/files/HollowMount/Drives/",
            "/data/data/com.hollow.mount/files/HollowMount/Encrypted/",
            "$LEGACY_DOWNLOAD_BASE_PATH/Drives/",
            "$LEGACY_DOWNLOAD_BASE_PATH/Encrypted/",
            "$LEGACY_DOT_BASE_PATH/Drives/",
            "$LEGACY_DOT_BASE_PATH/Encrypted/"
        )
        for (base in perAppBases) {
            if (norm.startsWith(base)) {
                val afterBase = norm.removePrefix(base)
                val slashIdx = afterBase.indexOf('/')
                return if (slashIdx >= 0) {
                    sanitizeRelative(afterBase.substring(slashIdx + 1))
                } else {
                    ""
                }
            }
        }

        // 2. Standard external storage prefixes
        val prefixes = listOf(
            "/storage/emulated/0/",
            "/storage/self/primary/",
            "/sdcard/",
            "/mnt/sdcard/"
        )
        for (p in prefixes) {
            if (norm.startsWith(p)) return sanitizeRelative(norm.removePrefix(p))
        }
        val roots = listOf("/storage/emulated/0", "/storage/self/primary", "/sdcard", "/mnt/sdcard")
        if (roots.any { norm == it }) return ""
        return sanitizeRelative(norm.trimStart('/'))
    }

    /**
     * Normalizes a relative path, stripping empty segments, `.` and popping `..` so that
     * the result never starts with `/` or contains `..` traversal components.
     */
    fun sanitizeRelative(relative: String): String {
        val norm = relative.replace("\\", "/").replace("\u0000", "")
        val out = ArrayList<String>()
        for (segment in norm.split('/')) {
            val trimmed = segment.trim()
            when (trimmed) {
                "", "." -> Unit
                ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                else -> out.add(trimmed)
            }
        }
        return out.joinToString("/")
    }

    fun normalizeLexicalAbsolutePath(absPath: String): String {
        val norm = absPath.replace("\\", "/").replace("\u0000", "")
        val out = ArrayList<String>()
        for (segment in norm.split('/')) {
            val trimmed = segment.trim()
            when (trimmed) {
                "", "." -> Unit
                ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                else -> out.add(trimmed)
            }
        }
        return "/" + out.joinToString("/")
    }

    /**
     * Sanitizes a single filename (such as `DISPLAY_NAME` in MediaStore or a user-entered name)
     * so it can never traverse directories.
     */
    fun sanitizeFileName(rawName: String, fallback: String = "unnamed_file"): String {
        val cleaned = rawName
            .replace("\\", "_")
            .replace("/", "_")
            .replace("\u0000", "")
            .trim()
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return fallback
        return cleaned
    }

    /**
     * Strictly verifies that [candidate] resolves inside [rootDir], preventing both `../`
     * traversal and sibling-prefix bypasses (e.g., `/root_evil` vs `/root`).
     *
     * Performs lexical segment normalization first, then verifies `canonicalPath` when available.
     * On Android 10–16, Bionic's `realpath()` calls `lstat("/data")` and `lstat("/data/local")`,
     * which SELinux denies with `EACCES` for `untrusted_app` even when directory search (`+x`) is
     * permitted. Pre-validating lexical containment ensures `EACCES` during `canonicalPath` never
     * causes false `SecurityException` crashes in hooked apps.
     */
    fun isPathInsideRoot(rootDir: File, candidate: File): Boolean {
        val rootLex = normalizeLexicalAbsolutePath(rootDir.absolutePath).trimEnd('/')
        val candLex = normalizeLexicalAbsolutePath(candidate.absolutePath).trimEnd('/')
        val lexicallyInside = candLex == rootLex || candLex.startsWith("$rootLex/")
        if (!lexicallyInside) return false

        return try {
            val rootCanon = rootDir.canonicalPath.trimEnd(File.separatorChar)
            val candCanon = candidate.canonicalPath.trimEnd(File.separatorChar)
            candCanon == rootCanon || candCanon.startsWith("$rootCanon${File.separator}")
        } catch (_: Throwable) {
            // Bionic realpath() may fail with EACCES on /data or /data/local on SELinux-enforcing devices;
            // verify each segment inside rootDir directly so symlinks inside the vault cannot escape.
            try {
                if (java.nio.file.Files.isSymbolicLink(File(rootLex).toPath())) return false
                if (candLex == rootLex) return true
                val rel = candLex.removePrefix("$rootLex/")
                var current = File(rootLex)
                for (segment in rel.split('/')) {
                    if (segment.isEmpty()) continue
                    current = File(current, segment)
                    if (java.nio.file.Files.isSymbolicLink(current.toPath())) return false
                }
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    /**
     * Resolves [relativePath] inside [rootDir] and guarantees via lexical and canonical path
     * verification that the resulting file cannot escape [rootDir].
     */
    fun resolveSafeChild(rootDir: File, relativePath: String): File {
        val cleanRel = sanitizeRelative(relativePath)
        val candidate = if (cleanRel.isEmpty()) rootDir else File(rootDir, cleanRel)
        if (!isPathInsideRoot(rootDir, candidate)) {
            throw SecurityException("Blocked path traversal outside sandbox root: $relativePath")
        }
        return candidate
    }
}
