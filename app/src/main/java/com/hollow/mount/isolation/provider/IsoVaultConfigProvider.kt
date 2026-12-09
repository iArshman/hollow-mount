package com.hollow.mount.isolation.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import com.hollow.mount.IsoVaultApp
import com.hollow.mount.isolation.model.IsolationMode
import com.hollow.mount.isolation.model.IsolationRuleManager
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException

/**
 * Authenticated IPC and Sandbox File-Descriptor Bridge between hooked target apps and Hollow Mount.
 *
 * Security model:
 *  1. Every request is authenticated via the kernel's [Binder.getCallingUid]. A caller can ONLY
 *     query rules or access sandbox files for a package that belongs to its own UID (verified via
 *     [ android.content.pm.PackageManager.getPackagesForUid ]).
 *  2. The target app's [IsolationMode] (`SHARED_WORKSPACE`, `SANDBOX_REDIRECT`, `ENCRYPTED_VAULT`,
 *     `FAKE_EMPTY`, `READ_ONLY`) is loaded authoritatively on the Manager side.
 *  3. All file operations are jailed inside that package's single canonical drive root via
 *     [IsolationRuleManager.resolveSafeChild] (canonical path verification prevents `..` and symlink escapes).
 *  4. Because Hollow Mount holds `MANAGE_EXTERNAL_STORAGE` on Android 11–16, serving sandbox
 *     [ParcelFileDescriptor]s and directory metadata through this provider guarantees that both
 *     the Manager and all hooked apps always read and write from the exact same physical location.
 */
class IsoVaultConfigProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.hollow.mount.provider"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY/rules")
        private const val TAG = "IsoVaultProvider"

        @Volatile
        var lastRemoteHookCallMs: Long = 0L
            private set

        fun hasRecentRemoteHookActivity(): Boolean = lastRemoteHookCallMs > 0L

        internal fun resetRemoteHookActivityForTests() {
            lastRemoteHookCallMs = 0L
        }

        const val METHOD_CHECK_ISOLATED = "check_isolated"
        const val METHOD_HEARTBEAT = "heartbeat"
        const val METHOD_STAT_SANDBOX = "stat_sandbox"
        const val METHOD_LIST_SANDBOX = "list_sandbox"
        const val METHOD_MKDIR_SANDBOX = "mkdir_sandbox"
        const val METHOD_CREATE_SANDBOX_FILE = "create_sandbox_file"
        const val METHOD_DELETE_SANDBOX = "delete_sandbox"
        const val METHOD_RENAME_SANDBOX = "rename_sandbox"
        const val METHOD_LIST_MEDIA_SANDBOX = "list_media_sandbox"

        private val MEDIA_EXTENSIONS = setOf(
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif",
            "mp4", "mkv", "3gp", "webm", "avi", "mov", "m4v",
            "mp3", "m4a", "wav", "ogg", "oga", "opus", "aac", "flac", "amr",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "txt", "csv", "rtf", "json", "xml", "zip", "rar", "7z", "apk", "vcf"
        )

        fun buildSandboxFileUri(pkg: String, relativePath: String): Uri {
            return Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("files")
                .appendPath(pkg)
                .appendQueryParameter("rel", IsolationRuleManager.sanitizeRelative(relativePath))
                .build()
        }

        fun notifyRuleChanged(context: Context, packageName: String) {
            try {
                val uri = Uri.withAppendedPath(CONTENT_URI, packageName)
                context.contentResolver.notifyChange(uri, null)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to notify provider change: ${e.message}")
            }
        }
    }

    override fun onCreate(): Boolean = true

    /** True when the Binder caller is allowed to act on [pkg]. */
    private fun callerMayAccess(pkg: String): Boolean {
        if (!IsolationRuleManager.isValidPackageName(pkg)) return false
        val ctx = context ?: return false
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) return true
        val owned = ctx.packageManager.getPackagesForUid(uid) ?: return false
        return pkg in owned
    }

    private data class RuleSnapshot(
        val configured: Boolean,
        val isolated: Boolean,
        val mode: IsolationMode,
        val whitelist: String,
        val blockPollution: Boolean
    )

    private fun loadRule(pkg: String): RuleSnapshot {
        val ctx = context
        val prefs = if (ctx != null) IsolationRuleManager.getReadableSharedPrefs(ctx) else null
        if (prefs != null && prefs.getBoolean("${pkg}_configured", false)) {
            val explicitlyDisabled = prefs.getBoolean("${pkg}_explicitly_disabled", false)
            val isolated = prefs.getBoolean("${pkg}_isolated", true) && !explicitlyDisabled
            val modeName = prefs.getString("${pkg}_mode", IsolationMode.SHARED_WORKSPACE.name)
                ?: IsolationMode.SHARED_WORKSPACE.name
            val parsedMode = IsolationMode.fromStoredName(modeName, IsolationMode.SHARED_WORKSPACE)
            return RuleSnapshot(
                configured = true,
                isolated = isolated,
                mode = parsedMode,
                whitelist = prefs.getString("${pkg}_whitelist", "") ?: "",
                blockPollution = prefs.getBoolean("${pkg}_pollution", true)
            )
        }

        val app = ctx?.applicationContext as? IsoVaultApp
        val cachedConfig = try {
            app?.configRepository?.configs?.value?.firstOrNull { it.packageName == pkg }
        } catch (_: Throwable) {
            null
        }
        if (cachedConfig != null) {
            return RuleSnapshot(
                configured = true,
                isolated = cachedConfig.isIsolated,
                mode = cachedConfig.isolationMode,
                whitelist = cachedConfig.whitelistedFolders,
                blockPollution = cachedConfig.blockRootPollution
            )
        }

        return RuleSnapshot(
            configured = false,
            isolated = false,
            mode = IsolationMode.SHARED_WORKSPACE,
            whitelist = "",
            blockPollution = false
        )
    }

    /**
     * Ensures the encrypted dm-crypt container is unlocked if auto-unlock is permitted for this
     * boot session. Returns true when the vault is accessible, or false when strictly locked.
     */
    private fun ensureVaultAccessibleForApp(pkg: String): Boolean {
        val ctx = context ?: return !com.hollow.mount.isolation.mount.EncryptedVaultManager.isEncryptedContainerLocked()
        if (!com.hollow.mount.isolation.mount.EncryptedVaultManager.isEncryptedContainerEnabled()) {
            return true
        }
        com.hollow.mount.isolation.mount.EncryptedVaultManager.ensureStateProbed(ctx)
        val callingPid = Binder.getCallingPid()
        if (com.hollow.mount.isolation.mount.EncryptedVaultManager.isEncryptedContainerActiveAndMounted()) {
            if (callingPid > 1 && callingPid != Process.myPid()) {
                com.hollow.mount.isolation.mount.EncryptedVaultManager.ensureMountedInPidIfNeeded(ctx, callingPid)
            }
            return true
        }
        val unlockRes = com.hollow.mount.isolation.mount.EncryptedVaultManager.unlockWithKeystoreBlocking(
            context = ctx,
            isolatedPackages = listOf(pkg),
            fromAppAutoUnlock = true
        )
        if (unlockRes.success && callingPid > 1 && callingPid != Process.myPid()) {
            com.hollow.mount.isolation.mount.EncryptedVaultManager.ensureMountedInPidIfNeeded(ctx, callingPid)
        }
        return unlockRes.success
    }

    private fun resolveInitializedDriveRoot(pkg: String, rule: RuleSnapshot): File {
        IsolationRuleManager.getActiveBaseFolderName(context)
        val root = IsolationRuleManager.getCanonicalDriveRoot(pkg, rule.mode)
        if (!ensureVaultAccessibleForApp(pkg)) {
            return root
        }
        if (!root.exists() || !root.canWrite()) {
            com.hollow.mount.isolation.mount.RootStorageShield.ensureMountedBlocking(pkg)
        }
        return IsolationRuleManager.initializeDriveStructure(root, pkg)
    }

    private fun isMediaFolderRelative(rel: String): Boolean {
        val lower = rel.lowercase()
        return lower == "dcim" || lower.startsWith("dcim/") ||
            lower == "pictures" || lower.startsWith("pictures/") ||
            lower == "movies" || lower.startsWith("movies/") ||
            lower == "music" || lower.startsWith("music/")
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val segments = uri.pathSegments
        if (segments.size < 2 || segments[0] != "files") {
            throw FileNotFoundException("Invalid sandbox file URI")
        }
        val pkg = segments[1]
        if (!callerMayAccess(pkg)) {
            throw SecurityException("Caller UID is not authorized for package $pkg")
        }

        val rule = loadRule(pkg)
        if (!rule.isolated) {
            throw FileNotFoundException("Package $pkg is not isolated")
        }

        val rel = uri.getQueryParameter("rel") ?: ""
        val cleanRel = IsolationRuleManager.sanitizeRelative(rel)
        if (cleanRel.isEmpty()) {
            throw FileNotFoundException("Cannot open root directory as a file")
        }

        val isWrite = mode.contains("w", ignoreCase = true) || mode.contains("a", ignoreCase = true)
        if (isWrite && rule.mode == IsolationMode.READ_ONLY) {
            throw FileNotFoundException("Blocked write in View Only (READ_ONLY) mode: $cleanRel")
        }

        val ext = cleanRel.substringAfterLast('.', "").lowercase()
        if (rule.mode == IsolationMode.FAKE_EMPTY && (ext in MEDIA_EXTENSIONS || isMediaFolderRelative(cleanRel))) {
            throw FileNotFoundException("Media hidden by Blank Gallery (FAKE_EMPTY) mode")
        }

        if (!ensureVaultAccessibleForApp(pkg)) {
            throw FileNotFoundException("HollowMount encrypted container is locked")
        }

        val driveRoot = resolveInitializedDriveRoot(pkg, rule)
        val targetFile = try {
            IsolationRuleManager.resolveSafeChild(driveRoot, cleanRel)
        } catch (se: SecurityException) {
            throw FileNotFoundException(se.message)
        }

        if (isWrite) {
            targetFile.parentFile?.let { parent ->
                if (!IsolationRuleManager.mkdirsInVault(parent, driveRoot)) {
                    com.hollow.mount.isolation.mount.RootStorageShield.ensureVaultDirWritableBlocking(parent)
                }
            }
            if (!targetFile.exists()) {
                val created = try { targetFile.createNewFile() } catch (_: Throwable) { false }
                if (!created && !targetFile.exists()) {
                    targetFile.parentFile?.let { parent ->
                        com.hollow.mount.isolation.mount.RootStorageShield.ensureVaultDirWritableBlocking(parent)
                    }
                    try { targetFile.createNewFile() } catch (_: Throwable) {}
                }
            }
            IsolationRuleManager.makeWorldAccessibleInVault(targetFile, driveRoot)
        } else if (!com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(targetFile) || !targetFile.isFile) {
            throw FileNotFoundException("Sandbox file not found: $cleanRel")
        }

        val pfdMode = ParcelFileDescriptor.parseMode(mode)
        return ParcelFileDescriptor.open(targetFile, pfdMode)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cursor = MatrixCursor(
            arrayOf("packageName", "isIsolated", "mode", "whitelistedFolders", "blockPollution", "explicitlyDisabled")
        )
        val pkg = uri.lastPathSegment ?: selectionArgs?.firstOrNull() ?: ""
        if (!callerMayAccess(pkg)) return cursor

        val rule = loadRule(pkg)
        cursor.addRow(
            arrayOf<Any>(
                pkg,
                if (rule.isolated) 1 else 0,
                rule.mode.name,
                rule.whitelist,
                if (rule.blockPollution) 1 else 0,
                if (rule.configured && !rule.isolated) 1 else 0
            )
        )
        return cursor
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val result = Bundle()

        if (method == METHOD_HEARTBEAT || method == "ping") {
            result.putBoolean("alive", true)
            result.putInt("version", 4)
            result.putLong("timestamp", System.currentTimeMillis())
            return result
        }

        val pkg = arg ?: ""
        if (!callerMayAccess(pkg)) {
            result.putString("error", "denied")
            return result
        }
        if (Binder.getCallingUid() != Process.myUid()) {
            lastRemoteHookCallMs = System.currentTimeMillis()
        }

        val rule = loadRule(pkg)
        if (method == METHOD_CHECK_ISOLATED) {
            val baseFolderName = IsolationRuleManager.getActiveBaseFolderName(context)
            val canonicalDriveRoot = IsolationRuleManager.getCanonicalDriveRoot(pkg, rule.mode)
            val vaultAccessible = if (rule.isolated) {
                ensureVaultAccessibleForApp(pkg).also { unlocked ->
                    if (unlocked) {
                        com.hollow.mount.isolation.mount.RootStorageShield.ensurePackageMountedAsync(pkg)
                    }
                }
            } else {
                true
            }
            val effectiveMode = if (rule.isolated && !vaultAccessible) IsolationMode.FAKE_EMPTY else rule.mode
            result.putBoolean("isConfigured", rule.configured)
            result.putBoolean("isIsolated", rule.isolated)
            result.putBoolean("explicitlyDisabled", rule.configured && !rule.isolated)
            result.putString("mode", effectiveMode.name)
            result.putString("whitelistedFolders", rule.whitelist)
            result.putBoolean("blockPollution", rule.blockPollution)
            result.putBoolean("vaultLocked", !vaultAccessible)
            result.putString("baseFolderName", baseFolderName)
            result.putString("canonicalDrivePath", canonicalDriveRoot.absolutePath)
            return result
        }

        if (!rule.isolated) {
            result.putString("error", "not_isolated")
            result.putBoolean("exists", false)
            result.putBoolean("ok", false)
            return result
        }
        if (!ensureVaultAccessibleForApp(pkg)) {
            result.putString("error", "vault_locked")
            result.putBoolean("exists", false)
            result.putBoolean("ok", false)
            result.putStringArray("names", emptyArray())
            result.putStringArrayList("relPaths", arrayListOf())
            result.putLongArray("sizes", LongArray(0))
            result.putLongArray("modifieds", LongArray(0))
            return result
        }
        val driveRoot = resolveInitializedDriveRoot(pkg, rule)

        when (method) {
            METHOD_STAT_SANDBOX -> {
                val rel = IsolationRuleManager.sanitizeRelative(extras?.getString("rel") ?: "")
                val ext = rel.substringAfterLast('.', "").lowercase()
                if (rule.mode == IsolationMode.FAKE_EMPTY && rel.isNotEmpty() && (ext in MEDIA_EXTENSIONS || isMediaFolderRelative(rel))) {
                    result.putBoolean("exists", false)
                    result.putBoolean("isDirectory", false)
                    result.putBoolean("isFile", false)
                    result.putLong("length", 0L)
                    result.putBoolean("canRead", false)
                    result.putBoolean("canWrite", false)
                    return result
                }
                val target = try {
                    IsolationRuleManager.resolveSafeChild(driveRoot, rel)
                } catch (_: SecurityException) {
                    result.putBoolean("exists", false)
                    return result
                }
                result.putBoolean("exists", target.exists())
                result.putBoolean("isDirectory", target.isDirectory)
                result.putBoolean("isFile", target.isFile)
                result.putLong("length", if (target.isFile) target.length() else 0L)
                result.putLong("lastModified", target.lastModified())
                result.putBoolean("canRead", target.exists() && target.canRead())
                result.putBoolean("canWrite", rule.mode != IsolationMode.READ_ONLY)
            }

            METHOD_LIST_SANDBOX -> {
                val rel = IsolationRuleManager.sanitizeRelative(extras?.getString("rel") ?: "")
                if (rule.mode == IsolationMode.FAKE_EMPTY && isMediaFolderRelative(rel)) {
                    result.putStringArray("names", emptyArray())
                    return result
                }
                val target = try {
                    IsolationRuleManager.resolveSafeChild(driveRoot, rel)
                } catch (_: SecurityException) {
                    result.putStringArray("names", emptyArray())
                    return result
                }
                val names = if (target.exists() && target.isDirectory) {
                    target.list()?.filter { name ->
                        if (rule.mode == IsolationMode.FAKE_EMPTY) {
                            val ext = name.substringAfterLast('.', "").lowercase()
                            ext !in MEDIA_EXTENSIONS
                        } else true
                    }?.toTypedArray() ?: emptyArray()
                } else emptyArray()
                result.putStringArray("names", names)
            }

            METHOD_MKDIR_SANDBOX -> {
                if (rule.mode == IsolationMode.READ_ONLY) {
                    result.putBoolean("ok", false)
                    return result
                }
                val rel = IsolationRuleManager.sanitizeRelative(extras?.getString("rel") ?: "")
                val target = try {
                    IsolationRuleManager.resolveSafeChild(driveRoot, rel)
                } catch (_: SecurityException) {
                    result.putBoolean("ok", false)
                    return result
                }
                var ok = if (target.exists() && target.isDirectory) {
                    true
                } else {
                    IsolationRuleManager.mkdirsInVault(target, driveRoot)
                }
                if (!ok || !target.canWrite()) {
                    com.hollow.mount.isolation.mount.RootStorageShield.ensureVaultDirWritableBlocking(target)
                    ok = target.exists() && target.isDirectory
                }
                if (ok) {
                    IsolationRuleManager.makeWorldAccessibleInVault(target, driveRoot)
                }
                result.putBoolean("ok", ok)
                result.putString("path", target.absolutePath)
            }

            METHOD_CREATE_SANDBOX_FILE -> {
                if (rule.mode == IsolationMode.READ_ONLY) {
                    result.putBoolean("ok", false)
                    return result
                }
                val rel = IsolationRuleManager.sanitizeRelative(extras?.getString("rel") ?: "")
                if (rel.isEmpty()) {
                    result.putBoolean("ok", false)
                    return result
                }
                val target = try {
                    IsolationRuleManager.resolveSafeChild(driveRoot, rel)
                } catch (_: SecurityException) {
                    result.putBoolean("ok", false)
                    return result
                }
                target.parentFile?.let { parent ->
                    if (!IsolationRuleManager.mkdirsInVault(parent, driveRoot)) {
                        com.hollow.mount.isolation.mount.RootStorageShield.ensureVaultDirWritableBlocking(parent)
                    }
                }
                var ok = try {
                    if (!target.exists()) target.createNewFile() else true
                } catch (_: Throwable) {
                    false
                }
                if (!ok && !target.exists()) {
                    target.parentFile?.let { parent ->
                        com.hollow.mount.isolation.mount.RootStorageShield.ensureVaultDirWritableBlocking(parent)
                    }
                    ok = try {
                        if (!target.exists()) target.createNewFile() else true
                    } catch (_: Throwable) {
                        false
                    }
                }
                if (ok) {
                    IsolationRuleManager.makeWorldAccessibleInVault(target, driveRoot)
                }
                result.putBoolean("ok", ok)
                result.putString("path", target.absolutePath)
            }

            METHOD_DELETE_SANDBOX -> {
                if (rule.mode == IsolationMode.READ_ONLY) {
                    result.putBoolean("ok", false)
                    return result
                }
                val rel = IsolationRuleManager.sanitizeRelative(extras?.getString("rel") ?: "")
                if (rel.isEmpty()) {
                    result.putBoolean("ok", false)
                    return result
                }
                val target = try {
                    IsolationRuleManager.resolveSafeChild(driveRoot, rel)
                } catch (_: SecurityException) {
                    result.putBoolean("ok", false)
                    return result
                }
                val ok = try { target.delete() } catch (_: Throwable) { false }
                result.putBoolean("ok", ok)
            }

            METHOD_RENAME_SANDBOX -> {
                if (rule.mode == IsolationMode.READ_ONLY) {
                    result.putBoolean("ok", false)
                    return result
                }
                val fromRel = IsolationRuleManager.sanitizeRelative(extras?.getString("fromRel") ?: "")
                val toRel = IsolationRuleManager.sanitizeRelative(extras?.getString("toRel") ?: "")
                if (fromRel.isEmpty() || toRel.isEmpty()) {
                    result.putBoolean("ok", false)
                    return result
                }
                try {
                    val src = IsolationRuleManager.resolveSafeChild(driveRoot, fromRel)
                    val dst = IsolationRuleManager.resolveSafeChild(driveRoot, toRel)
                    dst.parentFile?.let { parent ->
                        if (!IsolationRuleManager.mkdirsInVault(parent, driveRoot)) {
                            com.hollow.mount.isolation.mount.RootStorageShield.ensureVaultDirWritableBlocking(parent)
                        }
                    }
                    val ok = src.renameTo(dst)
                    result.putBoolean("ok", ok)
                    result.putString("path", dst.absolutePath)
                } catch (_: SecurityException) {
                    result.putBoolean("ok", false)
                }
            }

            METHOD_LIST_MEDIA_SANDBOX -> {
                if (rule.mode == IsolationMode.FAKE_EMPTY) {
                    result.putStringArrayList("relPaths", arrayListOf())
                    result.putLongArray("sizes", LongArray(0))
                    result.putLongArray("modifieds", LongArray(0))
                    return result
                }
                val filterType = extras?.getString("filterType") ?: "all"
                val searchDirs = listOf(
                    File(driveRoot, "DCIM"),
                    File(driveRoot, "Pictures"),
                    File(driveRoot, "Movies"),
                    File(driveRoot, "Download"),
                    File(driveRoot, "Downloads"),
                    File(driveRoot, "Music"),
                    File(driveRoot, "Android/media/$pkg"),
                    driveRoot
                )
                val seen = HashSet<String>()
                val seenNameAndSize = HashSet<String>()
                val found = mutableListOf<File>()
                var repairedAny = false
                for (dir in searchDirs) {
                    if (dir.exists() && !dir.canRead() && !repairedAny) {
                        repairedAny = true
                        com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(driveRoot)
                    }
                    if (dir.exists()) {
                        dir.walkTopDown()
                            .onEnter { d ->
                                if (d.exists() && !d.canRead() && !repairedAny) {
                                    repairedAny = true
                                    com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(d)
                                }
                                !IsolationRuleManager.shouldSkipMediaScanDirectory(d, driveRoot)
                            }
                            .maxDepth(8)
                            .filter { f ->
                                if (f.exists() && f.isFile && !f.canRead()) {
                                    com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(f)
                                }
                                val ext = f.extension.lowercase()
                                IsolationRuleManager.shouldIncludeMediaFile(f, driveRoot) &&
                                    ext in MEDIA_EXTENSIONS &&
                                    seen.add(f.absolutePath) &&
                                    seenNameAndSize.add("${f.name.lowercase()}|${f.length()}")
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
                            .take(1000)
                            .forEach { found.add(it) }
                    }
                }
                found.sortByDescending { it.lastModified() }
                val relPaths = ArrayList<String>(found.size)
                val sizes = LongArray(found.size)
                val modifieds = LongArray(found.size)
                found.forEachIndexed { idx, file ->
                    val rel = try {
                        file.relativeTo(driveRoot).path.replace("\\", "/")
                    } catch (_: Throwable) {
                        file.name
                    }
                    relPaths.add(rel)
                    sizes[idx] = file.length()
                    modifieds[idx] = file.lastModified()
                }
                result.putStringArrayList("relPaths", relPaths)
                result.putLongArray("sizes", sizes)
                result.putLongArray("modifieds", modifieds)
            }

            else -> result.putString("error", "unknown_method")
        }
        return result
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.$AUTHORITY.rule"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
