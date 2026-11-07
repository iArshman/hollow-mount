package com.hollow.mount.isolation.model

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import com.hollow.mount.IsoVaultApp
import java.io.File

/**
 * Central single-source-of-truth for storage isolation rules, canonical drive locations,
 * and path canonicalization / traversal guards.
 *
 * All components (FileManagerViewModel, IsoVaultConfigProvider, StorageIsolationHook) resolve
 * drive paths exclusively through this object so that the Manager and all hooked apps always
 * read and write from the exact same physical location on Android 10–16.
 */
object IsolationRuleManager {

    const val MODULE_PKG = "com.hollow.mount"
    const val MANAGER_PKG = "com.hollow.mount"
    const val PREFS_NAME = "isovault_rules"
    const val KEY_PICKER_POLICY = "global_picker_policy"

    /**
     * Root-shielded canonical storage root (`/storage/emulated/0/Android/data/com.hollow.mount/files/.HollowMount`),
     * bind-mounted by [com.hollow.mount.isolation.mount.RootStorageShield] to `/data/media/.hollow_mount`.
     */
    const val CANONICAL_BASE_PATH = "/storage/emulated/0/Android/data/com.hollow.mount/files/.HollowMount"
    const val HOLLOW_DRIVE_PATH = "$CANONICAL_BASE_PATH/Hollow_Drive"
    const val SEPARATE_DRIVES_BASE_PATH = "$CANONICAL_BASE_PATH/Drives"

    // Legacy locations
    const val LEGACY_DOWNLOAD_DOT_BASE_PATH = "/storage/emulated/0/Download/.HollowMount"
    const val LEGACY_DOWNLOAD_BASE_PATH = "/storage/emulated/0/Download/HollowMount"
    const val LEGACY_INTERNAL_BASE_PATH = "/data/user/0/com.hollow.mount/files/HollowMount"
    const val LEGACY_DOT_BASE_PATH = "/storage/emulated/0/.HollowMount"
    const val LEGACY_DOT_DRIVE_PATH = "$LEGACY_DOT_BASE_PATH/Hollow_Drive"
    const val LEGACY_DOT_SEPARATE_PATH = "$LEGACY_DOT_BASE_PATH/Drives"

    private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private val initializedDriveKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val STANDARD_TOP_LEVEL_DIRS = setOf(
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
        val whitelistedFolders: Set<String>,
        val pickerPolicy: PickerPolicy = PickerPolicy.ALLOW
    )

    fun isValidPackageName(pkg: String): Boolean =
        pkg.isNotEmpty() && pkg.length <= 255 && PACKAGE_REGEX.matches(pkg)

    fun sanitizePackageName(pkg: String): String {
        val trimmed = pkg.trim()
        return if (isValidPackageName(trimmed)) trimmed else trimmed.replace(Regex("[^A-Za-z0-9._]"), "_").trim('.')
    }

    /**
     * Returns true if [dir] should be skipped when scanning a sandbox drive for Gallery / MediaStore items.
     * Excludes WhatsApp/Telegram/app `Sent`, `Private`, `Stickers`, `Voice Notes`, `Backups`, `Databases`,
     * and any hidden dot-directory (`.Shared`, `.Statuses`, `.Thumbs`, `.Trash`, etc.) so outgoing sent copies
     * never duplicate camera captures in the Gallery.
     */
    fun shouldSkipMediaScanDirectory(dir: File, driveRoot: File): Boolean {
        if (dir.absolutePath == driveRoot.absolutePath) return false
        val name = dir.name.trim()
        if (name.isEmpty()) return false
        if (name.startsWith(".")) return true
        if (name.lowercase() in NON_GALLERY_DIR_NAMES) return true
        return false
    }

    /**
     * Returns true if [file] is a user-visible gallery media file inside [driveRoot] (not inside `Sent/`,
     * `Private/`, `Stickers/`, `Voice Notes/`, or any hidden `.` directory).
     */
    fun shouldIncludeMediaFile(file: File, driveRoot: File): Boolean {
        if (!file.isFile || file.name.startsWith(".") || file.length() <= 0L) return false
        val rel = try {
            file.relativeTo(driveRoot).path.replace("\\", "/")
        } catch (_: Throwable) {
            extractRelative(file.absolutePath)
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
     * Returns the single canonical physical directory for [pkg] and [mode] inside Hollow Mount's
     * root-bound tree.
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
     * Returns the target app's own private Scoped Storage mount point
     * (`/storage/emulated/0/Android/data/<pkg>/files/.HollowMount/...`), which is bind-mounted by
     * [com.hollow.mount.isolation.mount.RootStorageShield] to `/data/media/.hollow_mount/...`.
     */
    fun getAppProcessDriveRoot(pkg: String, mode: IsolationMode): File {
        val safePkg = sanitizePackageName(pkg)
        if (safePkg.isEmpty() || safePkg == MODULE_PKG) {
            return getCanonicalDriveRoot(pkg, mode)
        }
        val appBase = "/storage/emulated/0/Android/data/$safePkg/files/.HollowMount"
        return when (mode) {
            IsolationMode.SHARED_WORKSPACE,
            IsolationMode.READ_ONLY,
            IsolationMode.FAKE_EMPTY -> File(appBase, "Hollow_Drive")
            IsolationMode.SANDBOX_REDIRECT -> File(appBase, "Separate_Drive")
        }
    }

    /**
     * Ensures newly created files and parent directories inside the bind-mounted vault have
     * `0666`/`0777` permissions so Hollow Mount and other apps sharing `Hollow_Drive` can read
     * them immediately without waiting for a root `chmod` pass, while the outer `Android/data/<pkg>`
     * gate keeps Google Files and other non-enabled apps completely blocked.
     */
    @SuppressLint("SetWorldReadable", "SetWorldWritable")
    fun makeWorldAccessibleInVault(target: File, rootDir: File) {
        try {
            var cur: File? = target
            val rootPath = rootDir.absolutePath
            var depth = 0
            while (cur != null && depth < 8) {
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
            if (!nm.exists()) nm.createNewFile()
        } catch (_: Throwable) {}
    }

    fun clearInitializedCache() {
        initializedDriveKeys.clear()
    }

    /**
     * Ensures standard subdirectories and `.nomedia` markers exist inside [driveRoot].
     * Cached in-memory per `(driveRoot, pkg)` so repeated calls cost 0 disk I/O.
     */
    @SuppressLint("SetWorldReadable", "SetWorldWritable")
    fun initializeDriveStructure(driveRoot: File, pkg: String? = null): File {
        val cacheKey = "${driveRoot.absolutePath}|${pkg ?: ""}"
        if (initializedDriveKeys.contains(cacheKey) && driveRoot.exists()) {
            return driveRoot
        }
        try {
            val baseDir = File(CANONICAL_BASE_PATH)
            if (!baseDir.exists()) baseDir.mkdirs()
            ensureNoMedia(baseDir)

            if (!driveRoot.exists()) driveRoot.mkdirs()
            driveRoot.setReadable(true, false)
            driveRoot.setWritable(true, false)
            driveRoot.setExecutable(true, false)
            ensureNoMedia(driveRoot)

            val subDirs = mutableListOf(
                "DCIM",
                "DCIM/Camera",
                "DCIM/Snapchat",
                "Pictures",
                "Pictures/Snapchat",
                "Movies",
                "Download",
                "Downloads",
                "Documents",
                "Music"
            )
            if (!pkg.isNullOrBlank() && isValidPackageName(pkg)) {
                subDirs.add("Android/data/$pkg")
                subDirs.add("Android/media/$pkg")
                if (pkg.contains("whatsapp", ignoreCase = true)) {
                    val waPrefix = if (pkg == "com.whatsapp.w4b") "WhatsApp Business" else "WhatsApp"
                    listOf("Images", "Video", "Voice Notes", "Audio", "Documents", "Stickers", "Animated Gifs").forEach { mediaType ->
                        val relMedia = "Android/media/$pkg/$waPrefix/Media/$waPrefix $mediaType"
                        val legacyMedia = "$waPrefix/Media/$waPrefix $mediaType"
                        subDirs.add(relMedia)
                        subDirs.add("$relMedia/Sent")
                        subDirs.add("$relMedia/Private")
                        subDirs.add(legacyMedia)
                        subDirs.add("$legacyMedia/Sent")
                        subDirs.add("$legacyMedia/Private")
                    }
                }
            }
            for (sub in subDirs) {
                File(driveRoot, sub).apply {
                    if (!exists()) mkdirs()
                    setReadable(true, false)
                    setWritable(true, false)
                    setExecutable(true, false)
                    ensureNoMedia(this)
                }
            }
            initializedDriveKeys.add(cacheKey)
        } catch (_: Throwable) {
        }
        return driveRoot
    }

    fun publishPickerPolicy(policy: PickerPolicy) {
        val app = IsoVaultApp.instanceOrNull() ?: return
        try {
            getReadableSharedPrefs(app).edit().putString(KEY_PICKER_POLICY, policy.name).commit()
            ensureWorldReadable(app)
        } catch (_: Throwable) {
        }
    }

    @SuppressLint("WorldReadableFiles")
    @Suppress("DEPRECATION")
    fun isXSharedPrefsHooked(context: Context): Boolean {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE)
            true
        } catch (_: Throwable) {
            false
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
        allowSystemPicker: Boolean = true
    ) {
        val cleanWhitelist = whitelistedFolders.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        publish(
            pkg = packageName,
            isolated = true,
            mode = mode,
            blockRootPollution = blockRootPollution,
            whitelist = cleanWhitelist.joinToString(","),
            allowSystemPicker = allowSystemPicker
        )
        com.hollow.mount.isolation.mount.RootStorageShield.ensurePackageMountedAsync(packageName)
    }

    fun disableRule(
        packageName: String,
        mode: IsolationMode,
        blockRootPollution: Boolean,
        whitelistedFolders: Set<String>,
        allowSystemPicker: Boolean = true
    ) {
        publish(
            pkg = packageName,
            isolated = false,
            mode = mode,
            blockRootPollution = blockRootPollution,
            whitelist = whitelistedFolders.joinToString(","),
            allowSystemPicker = allowSystemPicker
        )
    }

    private fun publish(
        pkg: String,
        isolated: Boolean,
        mode: IsolationMode,
        blockRootPollution: Boolean,
        whitelist: String,
        allowSystemPicker: Boolean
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
                .putBoolean("${pkg}_picker_allow", allowSystemPicker)
                .commit()
            ensureWorldReadable(app)
        } catch (_: Throwable) {
        }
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
        if (firstSegment.startsWith(".") && firstSegment != ".nomedia" && !firstSegment.equals(".HollowMount", ignoreCase = true)) {
            return true
        }
        return false
    }

    /**
     * True if [path] is an external storage path that should be intercepted and redirected
     * into the app's virtual drive. Never intercepts paths already inside HollowMount's canonical root.
     */
    fun shouldInterceptExternalPath(pkg: String, path: String): Boolean {
        val norm = path.replace("\\", "/")
        if (!norm.startsWith("/storage/emulated/0") &&
            !norm.startsWith("/sdcard") &&
            !norm.startsWith("/mnt/sdcard") &&
            !norm.startsWith("/storage/self/primary")
        ) {
            return false
        }
        if (norm.startsWith(CANONICAL_BASE_PATH) ||
            norm.contains("/Download/HollowMount") ||
            norm.contains("/.HollowMount") ||
            norm.contains("/IsoVault_Sandbox") ||
            norm.contains("/hollow_drive") ||
            norm.contains("/hollow_drives") ||
            norm.contains("/Hollow_Workspace") ||
            norm.contains("/Hollow_Drives") ||
            (pkg.isNotBlank() && norm.contains("/Android/data/$pkg"))
        ) {
            return false
        }
        return true
    }

    fun extractRelative(path: String): String {
        val norm = path.replace("\\", "/")

        // 0. Handle any path inside `/.HollowMount/` or `/.hollow_mount/` (including per-app
        //    `/Android/data/<pkg>/files/.HollowMount/...` and `/data/media/.hollow_mount/...`)
        for (marker in listOf("/.HollowMount/", "/.hollow_mount/")) {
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
     * Strictly verifies that [candidate] resolves inside [rootDir] using canonical paths,
     * preventing both `../` traversal and sibling-prefix bypasses (e.g., `/root_evil` vs `/root`).
     */
    fun isPathInsideRoot(rootDir: File, candidate: File): Boolean {
        return try {
            val rootCanon = rootDir.canonicalPath.trimEnd(File.separatorChar)
            val candCanon = candidate.canonicalPath
            candCanon == rootCanon || candCanon.startsWith("$rootCanon${File.separator}")
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Resolves [relativePath] inside [rootDir] and guarantees via canonical path verification
     * that the resulting file cannot escape [rootDir].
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
