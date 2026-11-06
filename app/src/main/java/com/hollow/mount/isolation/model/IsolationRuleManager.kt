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
    const val PREFS_NAME = "isovault_rules"
    const val KEY_PICKER_POLICY = "global_picker_policy"

    /**
     * Canonical single-location private storage root inside Hollow Mount Manager's internal data directory.
     *
     * Why `/data/user/0/com.hollow.mount/files/HollowMount`:
     * 1. 100% hidden and inaccessible to the phone's system Gallery, Google Photos, MediaProvider FUSE,
     *    USB MTP, and all unhooked apps on the device (protected by Linux DAC 0700 + SELinux `app_data_file`).
     * 2. Directly readable/writable by Hollow Mount Manager (`com.hollow.mount`) for the File Manager,
     *    Gallery, and Vault.
     * 3. Accessed by authorized hooked apps exclusively through `IsoVaultConfigProvider` Binder IPC
     *    (`ParcelFileDescriptor` + `Os.dup`) while presenting virtual `/storage/emulated/0/...` paths.
     */
    const val CANONICAL_BASE_PATH = "/data/user/0/com.hollow.mount/files/HollowMount"
    const val HOLLOW_DRIVE_PATH = "$CANONICAL_BASE_PATH/Hollow_Drive"
    const val SEPARATE_DRIVES_BASE_PATH = "$CANONICAL_BASE_PATH/Drives"
    const val ENCRYPTED_DRIVES_BASE_PATH = "$CANONICAL_BASE_PATH/EncryptedDrives"

    // Legacy public paths migrated into private storage and purged automatically
    const val LEGACY_DOWNLOAD_BASE_PATH = "/storage/emulated/0/Download/HollowMount"
    const val LEGACY_DOT_BASE_PATH = "/storage/emulated/0/.HollowMount"
    const val LEGACY_DOT_DRIVE_PATH = "$LEGACY_DOT_BASE_PATH/Hollow_Drive"
    const val LEGACY_DOT_SEPARATE_PATH = "$LEGACY_DOT_BASE_PATH/Drives"

    private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    private val STANDARD_TOP_LEVEL_DIRS = setOf(
        "android", "dcim", "pictures", "movies", "music", "download", "downloads",
        "documents", "alarms", "audiobooks", "notifications", "podcasts", "ringtones", "recordings"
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
     * Returns the single canonical physical directory for [pkg] and [mode].
     */
    fun getCanonicalDriveRoot(pkg: String, mode: IsolationMode): File {
        return when (mode) {
            IsolationMode.SHARED_WORKSPACE,
            IsolationMode.READ_ONLY,
            IsolationMode.FAKE_EMPTY -> File(HOLLOW_DRIVE_PATH)
            IsolationMode.SANDBOX_REDIRECT -> File(SEPARATE_DRIVES_BASE_PATH, sanitizePackageName(pkg))
            IsolationMode.ENCRYPTED_VAULT -> File(ENCRYPTED_DRIVES_BASE_PATH, sanitizePackageName(pkg))
        }
    }

    /**
     * Ensures standard subdirectories exist inside [driveRoot] (inside Manager's private storage).
     */
    fun initializeDriveStructure(driveRoot: File, pkg: String? = null): File {
        try {
            if (!driveRoot.exists()) driveRoot.mkdirs()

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
                        subDirs.add("Android/media/$pkg/$waPrefix/Media/$waPrefix $mediaType")
                        subDirs.add("$waPrefix/Media/$waPrefix $mediaType")
                    }
                }
            }
            for (sub in subDirs) {
                File(driveRoot, sub).apply {
                    if (!exists()) mkdirs()
                }
            }
        } catch (_: Throwable) {
        }
        return driveRoot
    }

    /**
     * Migrates any files from legacy public locations (`/storage/emulated/0/Download/HollowMount`,
     * `/storage/emulated/0/.HollowMount`) into the private internal canonical location
     * (`/data/user/0/com.hollow.mount/files/HollowMount/...`), then deletes the public folders and
     * purges their stale MediaStore entries so nothing is visible to other apps on the phone.
     */
    fun migrateLegacyLocationsIfNeeded(context: Context) {
        try {
            val canonicalShared = File(HOLLOW_DRIVE_PATH).apply { mkdirs() }
            val legacySharedCandidates = listOf(
                File(LEGACY_DOWNLOAD_BASE_PATH, "Hollow_Drive"),
                File(LEGACY_DOT_DRIVE_PATH),
                File(context.filesDir, "hollow_drive"),
                File("/storage/emulated/0/Hollow_Workspace")
            )
            for (legacy in legacySharedCandidates) {
                if (legacy.exists() && legacy.isDirectory && legacy.absolutePath != canonicalShared.absolutePath) {
                    try {
                        legacy.copyRecursively(canonicalShared, overwrite = false)
                        legacy.deleteRecursively()
                    } catch (_: Throwable) {}
                }
            }

            val legacyDrivesDirs = listOf(
                File(LEGACY_DOWNLOAD_BASE_PATH, "Drives"),
                File(LEGACY_DOT_SEPARATE_PATH),
                File(context.filesDir, "hollow_drives"),
                File("/storage/emulated/0/Hollow_Drives")
            )
            for (parent in legacyDrivesDirs) {
                if (parent.exists() && parent.isDirectory && parent.absolutePath != SEPARATE_DRIVES_BASE_PATH) {
                    parent.listFiles()?.forEach { pkgDir ->
                        if (pkgDir.isDirectory && isValidPackageName(pkgDir.name)) {
                            val dst = File(SEPARATE_DRIVES_BASE_PATH, pkgDir.name).apply { mkdirs() }
                            try {
                                pkgDir.copyRecursively(dst, overwrite = false)
                            } catch (_: Throwable) {}
                        }
                    }
                    try { parent.deleteRecursively() } catch (_: Throwable) {}
                }
            }

            val legacyEncryptedDirs = listOf(
                File(LEGACY_DOWNLOAD_BASE_PATH, "EncryptedDrives"),
                File(LEGACY_DOT_BASE_PATH, "Encrypted")
            )
            for (parent in legacyEncryptedDirs) {
                if (parent.exists() && parent.isDirectory && parent.absolutePath != ENCRYPTED_DRIVES_BASE_PATH) {
                    parent.listFiles()?.forEach { pkgDir ->
                        if (pkgDir.isDirectory && isValidPackageName(pkgDir.name)) {
                            val dst = File(ENCRYPTED_DRIVES_BASE_PATH, pkgDir.name).apply { mkdirs() }
                            try {
                                pkgDir.copyRecursively(dst, overwrite = false)
                            } catch (_: Throwable) {}
                        }
                    }
                    try { parent.deleteRecursively() } catch (_: Throwable) {}
                }
            }

            // Delete public legacy root folders completely so they never appear in phone File Managers or Gallery
            for (publicRoot in listOf(File(LEGACY_DOWNLOAD_BASE_PATH), File(LEGACY_DOT_BASE_PATH))) {
                if (publicRoot.exists()) {
                    try { publicRoot.deleteRecursively() } catch (_: Throwable) {}
                }
            }

            // Purge any stale MediaStore rows that Android indexed from the old public Download/HollowMount folder
            try {
                val filesUri = android.provider.MediaStore.Files.getContentUri("external")
                context.contentResolver.delete(
                    filesUri,
                    "_data LIKE ? OR _data LIKE ?",
                    arrayOf("%/Download/HollowMount/%", "%/.HollowMount/%")
                )
            } catch (_: Throwable) {}
        } catch (_: Throwable) {
        }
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
        whitelistedFolders: Set<String> = emptySet()
    ) {
        val cleanWhitelist = whitelistedFolders.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        publish(
            pkg = packageName,
            isolated = true,
            mode = mode,
            blockRootPollution = blockRootPollution,
            whitelist = cleanWhitelist.joinToString(",")
        )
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

        // 1. If the path is already inside a canonical or legacy HollowMount drive root,
        //    strip the drive root prefix so extractRelative is 100% idempotent.
        val sharedPrefixes = listOf(
            "$HOLLOW_DRIVE_PATH/",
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
            "$ENCRYPTED_DRIVES_BASE_PATH/",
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
