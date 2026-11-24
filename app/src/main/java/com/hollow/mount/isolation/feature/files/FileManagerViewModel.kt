package com.hollow.mount.isolation.feature.files

import android.app.Application
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hollow.mount.IsoVaultApp
import com.hollow.mount.isolation.crypto.AesVaultCipher
import com.hollow.mount.isolation.data.entity.VaultFileItem
import com.hollow.mount.isolation.model.IsolationMode
import com.hollow.mount.isolation.model.IsolationRuleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class StorageRootType(val title: String, val subtitle: String) {
    WORKSPACE("Hollow Drive", "Default shared virtual storage & gallery"),
    APP_INTERNAL("Separate Drive", "Dedicated per-app storage volume"),
    SHARED_STORAGE("Phone Storage", "Real device storage")
}

data class SeparateAppDriveInfo(
    val packageName: String,
    val appName: String,
    val badge: String,
    val rootPath: String,
    val usedBytes: Long,
    val itemCount: Int
)

enum class FileSortField(val label: String) {
    NAME("Name"),
    DATE("Date"),
    SIZE("Size"),
    TYPE("Type")
}

enum class FileCategory {
    FOLDER,
    IMAGE,
    VIDEO,
    AUDIO,
    APK,
    ARCHIVE,
    CODE_OR_TEXT,
    PDF_OR_DOC,
    ENCRYPTED_VAULT,
    OTHER
}

enum class ClipboardMode {
    COPY,
    CUT
}

data class FileEntryItem(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val extension: String,
    val category: FileCategory,
    val childCount: Int = 0,
    val isReadable: Boolean = true,
    val isWritable: Boolean = true,
    val isHidden: Boolean = false
)

data class BreadcrumbSegment(
    val label: String,
    val absolutePath: String
)

data class StorageBreakdown(
    val totalDiskBytes: Long = 0L,
    val freeDiskBytes: Long = 0L,
    val usedDiskBytes: Long = 0L,
    val imagesBytes: Long = 0L,
    val videosBytes: Long = 0L,
    val audioBytes: Long = 0L,
    val docsAndCodeBytes: Long = 0L,
    val apksBytes: Long = 0L,
    val archivesBytes: Long = 0L,
    val encryptedVaultBytes: Long = 0L,
    val imagesCount: Int = 0,
    val videosCount: Int = 0,
    val audioCount: Int = 0,
    val docsAndCodeCount: Int = 0,
    val apksCount: Int = 0,
    val archivesCount: Int = 0
)

data class FilePropertiesDetail(
    val name: String,
    val absolutePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val itemCount: Int,
    val lastModified: Long,
    val permissions: String,
    val mimeType: String,
    val md5: String,
    val sha256: String
)

data class FileManagerUiState(
    val activeRoot: StorageRootType = StorageRootType.WORKSPACE,
    val activeSeparateDrivePkg: String? = null,
    val activeDriveTitle: String = "Hollow Drive",
    val activeCategoryFilter: Set<FileCategory>? = null,
    val rootPath: String = "",
    val currentPath: String = "",
    val breadcrumbs: List<BreadcrumbSegment> = emptyList(),
    val entries: List<FileEntryItem> = emptyList(),
    val selectedPaths: Set<String> = emptySet(),
    val clipboardPaths: List<String> = emptyList(),
    val clipboardMode: ClipboardMode = ClipboardMode.COPY,
    val searchQuery: String = "",
    val sortField: FileSortField = FileSortField.NAME,
    val sortAscending: Boolean = true,
    val isGridView: Boolean = false,
    val showHiddenFiles: Boolean = false,
    val isLoading: Boolean = false,
    val storageBreakdown: StorageBreakdown = StorageBreakdown(),
    val errorMessage: String? = null
)

class FileManagerViewModel(application: Application) : AndroidViewModel(application) {

    private val ctx = application
    private val isoApp = application as? IsoVaultApp
    private val workspaceRoot: File
        get() = resolveHollowDriveRoot(ctx)
    private val lockerDir: File by lazy { File(application.filesDir, "locker").apply { mkdirs() } }

    companion object {
        val SHARED_ROOT_PATH: String
            get() = IsolationRuleManager.CANONICAL_BASE_PATH
        val SHARED_DRIVE_PATH: String
            get() = IsolationRuleManager.HOLLOW_DRIVE_PATH
        val SEPARATE_DRIVES_BASE_PATH: String
            get() = IsolationRuleManager.SEPARATE_DRIVES_BASE_PATH

        fun resolveHollowDriveRoot(context: android.content.Context): File {
            IsolationRuleManager.getActiveBaseFolderName(context)
            val canonicalDrive = IsolationRuleManager.getCanonicalDriveRoot(
                pkg = context.packageName,
                mode = com.hollow.mount.isolation.model.IsolationMode.SHARED_WORKSPACE
            )
            var canUseCanonical = try {
                if (!canonicalDrive.exists()) canonicalDrive.mkdirs()
                IsolationRuleManager.makeWorldAccessibleInVault(canonicalDrive)
                canonicalDrive.exists() && (canonicalDrive.canWrite() || canonicalDrive.canRead())
            } catch (_: Throwable) {
                false
            }

            if (!canUseCanonical && File("/data/local").exists()) {
                try {
                    com.hollow.mount.isolation.mount.RootStorageShield.ensureMountedBlocking(null)
                    if (!canonicalDrive.exists()) canonicalDrive.mkdirs()
                    IsolationRuleManager.makeWorldAccessibleInVault(canonicalDrive)
                    canUseCanonical = canonicalDrive.exists()
                } catch (_: Throwable) {}
            }

            return if (canUseCanonical || File("/data/local").exists()) {
                IsolationRuleManager.initializeDriveStructure(canonicalDrive)
            } else {
                // Only used in JVM/Robolectric test environments where /data/local does not exist
                val folderName = IsolationRuleManager.getActiveBaseFolderName(context)
                File(context.filesDir, "$folderName/Hollow_Drive").apply { mkdirs() }
            }
        }

        fun resolveSeparateAppDriveRoot(
            context: android.content.Context,
            packageName: String,
            @Suppress("UNUSED_PARAMETER") mode: IsolationMode? = null
        ): File {
            IsolationRuleManager.getActiveBaseFolderName(context)
            val canonicalAppDrive = IsolationRuleManager.getCanonicalDriveRoot(packageName, IsolationMode.SANDBOX_REDIRECT)
            var canUseCanonical = try {
                if (!canonicalAppDrive.exists()) canonicalAppDrive.mkdirs()
                IsolationRuleManager.makeWorldAccessibleInVault(canonicalAppDrive)
                canonicalAppDrive.exists() && (canonicalAppDrive.canWrite() || canonicalAppDrive.canRead())
            } catch (_: Throwable) {
                false
            }

            if (!canUseCanonical && File("/data/local").exists()) {
                try {
                    com.hollow.mount.isolation.mount.RootStorageShield.ensureMountedBlocking(packageName)
                    if (!canonicalAppDrive.exists()) canonicalAppDrive.mkdirs()
                    IsolationRuleManager.makeWorldAccessibleInVault(canonicalAppDrive)
                    canUseCanonical = canonicalAppDrive.exists()
                } catch (_: Throwable) {}
            }

            return if (canUseCanonical || File("/data/local").exists()) {
                IsolationRuleManager.initializeDriveStructure(canonicalAppDrive, packageName)
            } else {
                val folderName = IsolationRuleManager.getActiveBaseFolderName(context)
                File(context.filesDir, "$folderName/Drives/${IsolationRuleManager.sanitizePackageName(packageName)}").apply { mkdirs() }
            }
        }

        fun resolveImportedFileName(resolver: android.content.ContentResolver, uri: Uri): String {
            val queriedName = try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } catch (_: Throwable) {
                null
            }
            val mime = try { resolver.getType(uri)?.lowercase() } catch (_: Throwable) { null }
            val extFromMime = mapMimeToExtension(mime)

            val rawSegment = queriedName
                ?.substringAfterLast('/')
                ?.substringAfterLast(':')
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment
                    ?.substringAfterLast('/')
                    ?.substringAfterLast(':')
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                ?: "imported_${System.currentTimeMillis()}"

            val cleaned = IsolationRuleManager.sanitizeFileName(rawSegment, "imported_${System.currentTimeMillis()}")
            val existingExt = if (cleaned.contains('.')) cleaned.substringAfterLast('.', "").lowercase() else ""
            val hasValidExtension = existingExt.length in 2..5 && existingExt.any { it.isLetter() }

            return if (hasValidExtension) {
                cleaned
            } else if (!extFromMime.isNullOrBlank()) {
                "${cleaned.trimEnd('.')}.$extFromMime"
            } else {
                cleaned
            }
        }

        fun mapMimeToExtension(mime: String?): String? {
            if (mime.isNullOrBlank()) return null
            return when (mime.lowercase()) {
                "image/jpeg", "image/jpg" -> "jpg"
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                "image/heic" -> "heic"
                "image/heif" -> "heif"
                "image/avif" -> "avif"
                "image/bmp" -> "bmp"
                "image/svg+xml" -> "svg"
                "video/mp4" -> "mp4"
                "video/x-matroska" -> "mkv"
                "video/quicktime" -> "mov"
                "video/webm" -> "webm"
                "video/3gpp" -> "3gp"
                "video/x-msvideo", "video/avi" -> "avi"
                "audio/mpeg", "audio/mp3" -> "mp3"
                "audio/mp4", "audio/x-m4a" -> "m4a"
                "audio/ogg", "application/ogg" -> "ogg"
                "audio/opus" -> "opus"
                "audio/x-wav", "audio/wav" -> "wav"
                "audio/flac" -> "flac"
                "audio/aac" -> "aac"
                "audio/amr" -> "amr"
                "application/pdf" -> "pdf"
                "application/zip", "application/x-zip-compressed" -> "zip"
                "application/vnd.rar", "application/x-rar-compressed" -> "rar"
                "application/x-7z-compressed" -> "7z"
                "application/vnd.android.package-archive" -> "apk"
                "text/plain" -> "txt"
                "text/csv" -> "csv"
                "application/json" -> "json"
                "text/xml", "application/xml" -> "xml"
                "application/msword" -> "doc"
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
                "application/vnd.ms-excel" -> "xls"
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
                "application/vnd.ms-powerpoint" -> "ppt"
                "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
                "text/x-vcard", "text/vcard" -> "vcf"
                else -> android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            }
        }

        fun ensureExtensionMatchesHeaderIfNeeded(file: File, declaredMime: String? = null): File {
            if (!file.exists() || !file.isFile) return file
            val ext = file.extension.lowercase()
            if (ext.length in 2..5 && ext.any { it.isLetter() } && ext != "bin" && ext != "dat") {
                return file
            }
            val detectedExt = mapMimeToExtension(declaredMime) ?: sniffHeaderExtension(file) ?: return file
            val baseName = file.nameWithoutExtension.ifBlank { "imported_${System.currentTimeMillis()}" }
            val parent = file.parentFile ?: return file
            var renamed = File(parent, "$baseName.$detectedExt")
            var idx = 1
            while (renamed.exists() && renamed.absolutePath != file.absolutePath) {
                renamed = File(parent, "${baseName}_$idx.$detectedExt")
                idx++
            }
            return if (file.renameTo(renamed)) renamed else file
        }

        private fun sniffHeaderExtension(file: File): String? {
            return try {
                val header = ByteArray(16)
                val read = FileInputStream(file).use { it.read(header) }
                if (read < 4) return null
                val b0 = header[0].toInt() and 0xFF
                val b1 = header[1].toInt() and 0xFF
                val b2 = header[2].toInt() and 0xFF
                val b3 = header[3].toInt() and 0xFF
                when {
                    b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF -> "jpg"
                    b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47 -> "png"
                    b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38 -> "gif"
                    b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 && read >= 12 &&
                        header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() -> "webp"
                    read >= 8 && header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                        header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte() -> "mp4"
                    b0 == 0x1A && b1 == 0x45 && b2 == 0xDF && b3 == 0xA3 -> "mkv"
                    (b0 == 0x49 && b1 == 0x44 && b2 == 0x33) || (b0 == 0xFF && (b1 and 0xE0) == 0xE0) -> "mp3"
                    b0 == 0x4F && b1 == 0x67 && b2 == 0x67 && b3 == 0x53 -> "ogg"
                    b0 == 0x25 && b1 == 0x50 && b2 == 0x44 && b3 == 0x46 -> "pdf"
                    b0 == 0x50 && b1 == 0x4B && b2 == 0x03 && b3 == 0x04 -> "zip"
                    else -> null
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    private val thumbCache = object : android.util.LruCache<String, android.graphics.Bitmap>(96) {}

    private val _uiState = MutableStateFlow(
        FileManagerUiState(
            activeRoot = StorageRootType.WORKSPACE,
            activeSeparateDrivePkg = null,
            activeDriveTitle = "Hollow Drive",
            rootPath = SHARED_DRIVE_PATH,
            currentPath = SHARED_DRIVE_PATH
        )
    )
    val uiState: StateFlow<FileManagerUiState> = _uiState.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val resolvedRoot = workspaceRoot.absolutePath
            _uiState.update { state ->
                if (state.activeRoot == StorageRootType.WORKSPACE) {
                    state.copy(rootPath = resolvedRoot, currentPath = resolvedRoot)
                } else {
                    state
                }
            }
            refreshDirectory()
            refreshStorageBreakdown()
        }
        viewModelScope.launch(Dispatchers.IO) {
            isoApp?.settingsRepository?.settings?.collect { appSettings ->
                val newRoot = resolveHollowDriveRoot(ctx).absolutePath
                var shouldRefresh = false
                _uiState.update { state ->
                    if (state.activeRoot == StorageRootType.WORKSPACE && state.rootPath != newRoot) {
                        shouldRefresh = true
                        state.copy(
                            rootPath = newRoot,
                            currentPath = newRoot,
                            activeDriveTitle = appSettings.customDriveName.removePrefix(".").ifBlank { "Hollow Drive" }
                        )
                    } else {
                        state
                    }
                }
                if (shouldRefresh) {
                    refreshDirectory()
                    refreshStorageBreakdown()
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            com.hollow.mount.isolation.mount.RootStorageShield.mountEpoch.collect { epoch ->
                if (epoch > 0L) {
                    val canonicalDrive = IsolationRuleManager.getCanonicalDriveRoot(
                        pkg = ctx.packageName,
                        mode = IsolationMode.SHARED_WORKSPACE
                    )
                    IsolationRuleManager.initializeDriveStructure(canonicalDrive)
                    refreshDirectory()
                    refreshStorageBreakdown()
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            var prevMounted: Boolean? = null
            var prevEnabled: Boolean? = null
            com.hollow.mount.isolation.mount.EncryptedVaultManager.state.collect { vaultSt ->
                if (prevMounted != null && (prevMounted != vaultSt.isMounted || prevEnabled != vaultSt.isEnabledInSettings)) {
                    refreshDirectory()
                    refreshStorageBreakdown()
                }
                prevMounted = vaultSt.isMounted
                prevEnabled = vaultSt.isEnabledInSettings
            }
        }
    }

    fun clearNotice() {
        _notice.value = null
    }


    // ---- Navigation & Root Switching -------------------------------------------------------

    private fun resolveRootDir(type: StorageRootType): File {
        return when (type) {
            StorageRootType.WORKSPACE -> workspaceRoot.apply { mkdirs() }
            StorageRootType.APP_INTERNAL -> ctx.filesDir
            StorageRootType.SHARED_STORAGE -> {
                val ext = Environment.getExternalStorageDirectory()
                if (ext != null && ext.exists() && ext.canRead()) {
                    ext
                } else {
                    ctx.getExternalFilesDir(null) ?: workspaceRoot
                }
            }
        }
    }

    fun switchStorageRoot(type: StorageRootType, subDirName: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val rootDir = resolveRootDir(type)
            val targetDir = if (!subDirName.isNullOrBlank()) {
                File(rootDir, subDirName).apply { try { mkdirs() } catch (_: Throwable) {} }
            } else {
                rootDir
            }
            _uiState.update {
                it.copy(
                    activeRoot = type,
                    activeSeparateDrivePkg = null,
                    activeDriveTitle = type.title,
                    activeCategoryFilter = null,
                    rootPath = rootDir.absolutePath,
                    currentPath = targetDir.absolutePath,
                    selectedPaths = emptySet(),
                    searchQuery = "",
                    errorMessage = null
                )
            }
            refreshDirectory()
            refreshStorageBreakdown()
        }
    }

    fun openCategoryFilter(categories: Set<FileCategory>, title: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val rootDir = resolveRootDir(StorageRootType.WORKSPACE)
            _uiState.update {
                it.copy(
                    activeRoot = StorageRootType.WORKSPACE,
                    activeSeparateDrivePkg = null,
                    activeDriveTitle = title,
                    activeCategoryFilter = categories,
                    rootPath = rootDir.absolutePath,
                    currentPath = rootDir.absolutePath,
                    selectedPaths = emptySet(),
                    searchQuery = "",
                    errorMessage = null
                )
            }
            refreshDirectory()
            refreshStorageBreakdown()
        }
    }

    fun openSeparateAppDrive(packageName: String, appName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            com.hollow.mount.isolation.mount.RootStorageShield.ensurePackageMountedAsync(packageName)
            val driveDir = resolveSeparateAppDriveRoot(ctx, packageName)
            val targetDir = resolveBestAppStartFolder(driveDir, packageName)
            _uiState.update {
                it.copy(
                    activeRoot = StorageRootType.APP_INTERNAL,
                    activeSeparateDrivePkg = packageName,
                    activeDriveTitle = "$appName Drive",
                    activeCategoryFilter = null,
                    rootPath = driveDir.absolutePath,
                    currentPath = targetDir.absolutePath,
                    selectedPaths = emptySet(),
                    searchQuery = "",
                    errorMessage = null
                )
            }
            refreshDirectory()
            refreshStorageBreakdown()
        }
    }

    /**
     * Opens an isolated app's folder inside the shared Hollow Drive (e.g. WhatsApp's
     * `Android/media/com.whatsapp/WhatsApp/Media` or `Android/media/<pkg>`) so the user can
     * browse that app's isolated files with a single tap from the Files home screen.
     */
    fun openAppWorkspaceFolder(packageName: String, appName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            com.hollow.mount.isolation.mount.RootStorageShield.ensurePackageMountedAsync(packageName)
            val rootDir = resolveRootDir(StorageRootType.WORKSPACE)
            IsolationRuleManager.initializeDriveStructure(rootDir, packageName)
            val targetDir = resolveBestAppStartFolder(rootDir, packageName)
            _uiState.update {
                it.copy(
                    activeRoot = StorageRootType.WORKSPACE,
                    activeSeparateDrivePkg = null,
                    activeDriveTitle = "Hollow Drive",
                    activeCategoryFilter = null,
                    rootPath = rootDir.absolutePath,
                    currentPath = targetDir.absolutePath,
                    selectedPaths = emptySet(),
                    searchQuery = "",
                    errorMessage = null
                )
            }
            refreshDirectory()
            refreshStorageBreakdown()
        }
    }

    private fun resolveBestAppStartFolder(driveRoot: File, packageName: String): File {
        if (packageName.contains("whatsapp", ignoreCase = true)) {
            val waPrefix = if (packageName == "com.whatsapp.w4b") "WhatsApp Business" else "WhatsApp"
            val candidates = listOf(
                File(driveRoot, "Android/media/$packageName/$waPrefix/Media"),
                File(driveRoot, "$waPrefix/Media"),
                File(driveRoot, "Android/media/$packageName")
            )
            for (c in candidates) {
                if (c.exists() && c.isDirectory) return c
            }
            return candidates.first().apply { try { mkdirs() } catch (_: Throwable) {} }
        }
        if (packageName.contains("snapchat", ignoreCase = true)) {
            val candidates = listOf(
                File(driveRoot, "Pictures/Snapchat"),
                File(driveRoot, "DCIM/Snapchat"),
                File(driveRoot, "Android/media/$packageName")
            )
            for (c in candidates) {
                if (c.exists() && c.isDirectory && (c.list()?.isNotEmpty() == true)) return c
            }
        }
        val appMedia = File(driveRoot, "Android/media/$packageName")
        if (appMedia.exists() && appMedia.isDirectory && (appMedia.list()?.isNotEmpty() == true)) {
            return appMedia
        }
        return driveRoot
    }

    fun inspectSeparateDriveStats(packageName: String, appName: String, badge: String): SeparateAppDriveInfo {
        val dir = resolveSeparateAppDriveRoot(ctx, packageName)
        var bytes = 0L
        var count = 0
        try {
            dir.walkTopDown().maxDepth(10).forEach { f ->
                if (f.absolutePath != dir.absolutePath && !f.name.startsWith(".")) {
                    count++
                    if (f.isFile) bytes += f.length()
                }
            }
        } catch (_: Throwable) {}
        return SeparateAppDriveInfo(
            packageName = packageName,
            appName = appName,
            badge = badge,
            rootPath = dir.absolutePath,
            usedBytes = bytes,
            itemCount = count
        )
    }

    fun navigateToPath(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val target = File(path)
            if (!target.exists()) {
                try { target.mkdirs() } catch (_: Throwable) {}
            }
            if (!target.exists() || !target.isDirectory) {
                _notice.value = "Folder is not accessible."
                return@launch
            }
            _uiState.update {
                it.copy(
                    currentPath = target.absolutePath,
                    selectedPaths = emptySet(),
                    searchQuery = ""
                )
            }
            refreshDirectory()
        }
    }

    fun navigateUp(): Boolean {
        val state = _uiState.value
        val current = File(state.currentPath)
        val root = File(state.rootPath)
        if (current.absolutePath == root.absolutePath) return false
        val parent = current.parentFile ?: return false
        if (!parent.absolutePath.startsWith(root.absolutePath)) {
            navigateToPath(root.absolutePath)
        } else {
            navigateToPath(parent.absolutePath)
        }
        return true
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        refreshDirectory()
    }

    fun setSort(field: FileSortField, ascending: Boolean = _uiState.value.sortAscending) {
        _uiState.update { it.copy(sortField = field, sortAscending = ascending) }
        refreshDirectory()
    }

    fun toggleSortDirection() {
        _uiState.update { it.copy(sortAscending = !it.sortAscending) }
        refreshDirectory()
    }

    fun toggleGridView() {
        _uiState.update { it.copy(isGridView = !it.isGridView) }
    }

    fun toggleShowHiddenFiles() {
        _uiState.update { it.copy(showHiddenFiles = !it.showHiddenFiles) }
        refreshDirectory()
    }

    // ---- Selection & Clipboard -------------------------------------------------------------

    fun toggleSelection(path: String) {
        _uiState.update { state ->
            val next = state.selectedPaths.toMutableSet()
            if (!next.add(path)) next.remove(path)
            state.copy(selectedPaths = next)
        }
    }

    fun selectAll() {
        _uiState.update { state ->
            state.copy(selectedPaths = state.entries.map { it.path }.toSet())
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedPaths = emptySet()) }
    }

    fun copySelectedToClipboard() {
        val selected = _uiState.value.selectedPaths.toList()
        if (selected.isEmpty()) return
        _uiState.update {
            it.copy(
                clipboardPaths = selected,
                clipboardMode = ClipboardMode.COPY,
                selectedPaths = emptySet()
            )
        }
        _notice.value = "${selected.size} item(s) copied to clipboard. Open destination folder and tap Paste."
    }

    fun cutSelectedToClipboard() {
        val selected = _uiState.value.selectedPaths.toList()
        if (selected.isEmpty()) return
        _uiState.update {
            it.copy(
                clipboardPaths = selected,
                clipboardMode = ClipboardMode.CUT,
                selectedPaths = emptySet()
            )
        }
        _notice.value = "${selected.size} item(s) ready to move. Open destination folder and tap Paste."
    }

    fun clearClipboard() {
        _uiState.update { it.copy(clipboardPaths = emptyList()) }
    }

    fun pasteClipboardHere() {
        val state = _uiState.value
        val destDir = File(state.currentPath).apply { mkdirs() }
        val sources = state.clipboardPaths.map { File(it) }.filter { it.exists() }
        if (sources.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            var processed = 0
            for (src in sources) {
                try {
                    if (src.isDirectory && IsolationRuleManager.isPathInsideRoot(src, destDir)) {
                        _notice.value = "Cannot copy/move a folder into itself."
                        continue
                    }
                    val target = uniqueDestination(destDir, src.name)
                    if (src.isDirectory) {
                        src.copyRecursively(target, overwrite = false)
                    } else {
                        src.copyTo(target, overwrite = false)
                    }
                    IsolationRuleManager.makeWorldAccessibleInVault(target)
                    if (state.clipboardMode == ClipboardMode.CUT) {
                        src.deleteRecursively()
                    }
                    processed++
                } catch (_: Exception) {
                }
            }
            if (processed > 0 && IsolationRuleManager.isVaultPath(destDir.absolutePath)) {
                com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(destDir)
            }
            val verb = if (state.clipboardMode == ClipboardMode.CUT) "Moved" else "Pasted"
            _uiState.update {
                it.copy(
                    clipboardPaths = if (state.clipboardMode == ClipboardMode.CUT) emptyList() else it.clipboardPaths,
                    isLoading = false
                )
            }
            _notice.value = "$verb $processed item(s) into ${destDir.name}."
            refreshDirectory()
            refreshStorageBreakdown()
        }
    }

    /**
     * Directly copies or moves files/folders from Phone Storage (or any folder) into Hollow Drive's
     * appropriate media/document subfolders and repairs SELinux/DAC permissions so WhatsApp and
     * isolated apps can immediately access them.
     */
    fun copyEntriesToHollowDrive(paths: List<String>, move: Boolean = false) {
        if (paths.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            val hollowRoot = workspaceRoot.apply { mkdirs() }
            var processed = 0
            for (p in paths) {
                try {
                    val src = File(p)
                    if (!src.exists()) continue
                    val targetFolder = if (src.isDirectory) {
                        hollowRoot
                    } else {
                        val sub = when (categorizeFile(src)) {
                            FileCategory.IMAGE -> "Pictures"
                            FileCategory.VIDEO -> "Movies"
                            FileCategory.AUDIO -> "Music"
                            else -> "Download"
                        }
                        File(hollowRoot, sub).apply { mkdirs() }
                    }
                    val dst = uniqueDestination(targetFolder, src.name)
                    if (src.isDirectory) {
                        src.copyRecursively(dst, overwrite = false)
                    } else {
                        src.copyTo(dst, overwrite = false)
                    }
                    IsolationRuleManager.makeWorldAccessibleInVault(dst, hollowRoot)
                    if (move) {
                        src.deleteRecursively()
                    }
                    processed++
                } catch (_: Exception) {
                }
            }
            if (processed > 0) {
                com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking()
            }
            val verb = if (move) "Moved" else "Copied"
            _uiState.update { it.copy(selectedPaths = emptySet(), isLoading = false) }
            _notice.value = "$verb $processed item(s) to Hollow Drive."
            refreshDirectory()
            refreshStorageBreakdown()
        }
    }

    suspend fun loadEntryThumbnail(entry: FileEntryItem, maxSidePx: Int = 192): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        if (entry.isDirectory) return@withContext null
        val cacheKey = "${entry.path}|${entry.lastModified}|$maxSidePx"
        thumbCache.get(cacheKey)?.let { return@withContext it }

        val file = File(entry.path)
        if (!file.exists() || !file.canRead()) return@withContext null

        val bmp: android.graphics.Bitmap? = try {
            when (entry.category) {
                FileCategory.IMAGE -> {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
                    var sample = 1
                    while ((bounds.outWidth / sample) > maxSidePx * 2 || (bounds.outHeight / sample) > maxSidePx * 2) {
                        sample *= 2
                    }
                    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
                }
                FileCategory.VIDEO -> {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        try {
                            android.media.ThumbnailUtils.createVideoThumbnail(
                                file,
                                android.util.Size(maxSidePx, maxSidePx),
                                null
                            )
                        } catch (_: Throwable) { null }
                    } else {
                        null
                    } ?: run {
                        val retriever = android.media.MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(file.absolutePath)
                            retriever.getFrameAtTime(1000000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                ?: retriever.getFrameAtTime()
                        } catch (_: Throwable) {
                            null
                        } finally {
                            try { retriever.release() } catch (_: Throwable) {}
                        }
                    }
                }
                FileCategory.APK -> {
                    val pm = ctx.packageManager
                    val pkgInfo = pm.getPackageArchiveInfo(file.absolutePath, 0)
                    val appInfo = pkgInfo?.applicationInfo
                    if (appInfo != null) {
                        appInfo.sourceDir = file.absolutePath
                        appInfo.publicSourceDir = file.absolutePath
                        val drawable = appInfo.loadIcon(pm)
                        val out = android.graphics.Bitmap.createBitmap(
                            maxSidePx.coerceAtMost(128),
                            maxSidePx.coerceAtMost(128),
                            android.graphics.Bitmap.Config.ARGB_8888
                        )
                        val canvas = android.graphics.Canvas(out)
                        drawable.setBounds(0, 0, canvas.width, canvas.height)
                        drawable.draw(canvas)
                        out
                    } else null
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }

        if (bmp != null) {
            thumbCache.put(cacheKey, bmp)
        }
        bmp
    }

    // ---- Directory Listing & Storage Analyzer ----------------------------------------------

    fun refreshDirectory() {
        viewModelScope.launch(Dispatchers.IO) {
            val state = _uiState.value
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }

            val rootFile = File(state.rootPath)
            val currentDir = File(state.currentPath)

            // Build breadcrumbs
            val crumbs = mutableListOf<BreadcrumbSegment>()
            crumbs.add(BreadcrumbSegment(state.activeDriveTitle.ifBlank { state.activeRoot.title }, rootFile.absolutePath))
            if (currentDir.absolutePath.startsWith(rootFile.absolutePath) && currentDir.absolutePath != rootFile.absolutePath) {
                val rel = currentDir.absolutePath.removePrefix(rootFile.absolutePath).trimStart('/')
                var running = rootFile.absolutePath
                for (part in rel.split('/').filter { it.isNotEmpty() }) {
                    running = "$running/$part"
                    crumbs.add(BreadcrumbSegment(part, running))
                }
            }

            if (IsolationRuleManager.isVaultPath(currentDir.absolutePath)) {
                if (com.hollow.mount.isolation.mount.EncryptedVaultManager.isEncryptedContainerLocked()) {
                    _uiState.update {
                        it.copy(
                            breadcrumbs = crumbs,
                            entries = emptyList(),
                            isLoading = false,
                            errorMessage = "Encrypted Hollow Mount is locked — tap Unlock in the top bar."
                        )
                    }
                    return@launch
                }
                if (!currentDir.exists()) {
                    try {
                        currentDir.mkdirs()
                        IsolationRuleManager.makeWorldAccessibleInVault(currentDir)
                    } catch (_: Throwable) {}
                }
                val readableDirectly = currentDir.exists() && currentDir.canRead() && currentDir.listFiles() != null
                if (!readableDirectly) {
                    if (com.hollow.mount.isolation.mount.RootStorageShield.mountEpoch.value == 0L) {
                        com.hollow.mount.isolation.mount.RootStorageShield.ensureMountedBlocking(state.activeSeparateDrivePkg)
                    }
                    if (!currentDir.exists() || !currentDir.canRead() || currentDir.listFiles() == null) {
                        com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(currentDir)
                        if (!currentDir.exists()) {
                            try {
                                currentDir.mkdirs()
                                IsolationRuleManager.makeWorldAccessibleInVault(currentDir)
                            } catch (_: Throwable) {}
                        }
                    }
                }
            }

            if (!currentDir.exists() || !currentDir.canRead()) {
                _uiState.update {
                    it.copy(
                        breadcrumbs = crumbs,
                        entries = emptyList(),
                        isLoading = false,
                        errorMessage = "This folder cannot be read directly without additional storage access."
                    )
                }
                return@launch
            }

            val categoryFilter = state.activeCategoryFilter
            val rawFiles: List<File> = if (categoryFilter != null) {
                val roots = linkedSetOf<File>().apply {
                    add(workspaceRoot)
                    val drivesDir = File(SEPARATE_DRIVES_BASE_PATH)
                    if (drivesDir.exists()) add(drivesDir)
                }
                val seen = HashSet<String>()
                val collected = mutableListOf<File>()
                for (r in roots) {
                    if (!r.exists()) continue
                    r.walkTopDown().maxDepth(10).forEach { f ->
                        if (f.isFile &&
                            !f.name.startsWith(".") &&
                            seen.add(f.absolutePath) &&
                            categorizeFile(f) in categoryFilter &&
                            (state.searchQuery.isBlank() || f.name.contains(state.searchQuery, ignoreCase = true))
                        ) {
                            collected.add(f)
                        }
                    }
                }
                collected
            } else if (state.searchQuery.isNotBlank()) {
                currentDir.walkTopDown()
                    .maxDepth(10)
                    .filter { f ->
                        f.absolutePath != currentDir.absolutePath &&
                            (state.showHiddenFiles || !f.name.startsWith(".")) &&
                            f.name.contains(state.searchQuery, ignoreCase = true)
                    }
                    .take(250)
                    .toList()
            } else {
                var listed = currentDir.listFiles()
                if (listed == null && IsolationRuleManager.isVaultPath(currentDir.absolutePath)) {
                    com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(currentDir)
                    listed = currentDir.listFiles()
                }
                listed?.filter { f ->
                    state.showHiddenFiles || !f.name.startsWith(".")
                } ?: emptyList()
            }

            val mapped = rawFiles.map { f -> toEntryItem(f) }
            val comparator = when (state.sortField) {
                FileSortField.NAME -> compareBy<FileEntryItem> { it.name.lowercase() }
                FileSortField.DATE -> compareBy<FileEntryItem> { it.lastModified }
                FileSortField.SIZE -> compareBy<FileEntryItem> { it.sizeBytes }
                FileSortField.TYPE -> compareBy<FileEntryItem> { it.extension.lowercase() }.thenBy { it.name.lowercase() }
            }
            val directedComparator = if (state.sortAscending) comparator else comparator.reversed()
            // Always keep folders grouped at top
            val sorted = mapped.sortedWith(compareByDescending<FileEntryItem> { it.isDirectory }.then(directedComparator))

            _uiState.update {
                it.copy(
                    breadcrumbs = crumbs,
                    entries = sorted,
                    isLoading = false
                )
            }
        }
    }

    fun refreshStorageBreakdown() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val activeDrive = workspaceRoot.apply { mkdirs() }
                val statTarget = if (activeDrive.exists()) activeDrive.absolutePath else ctx.filesDir.absolutePath
                val stat = StatFs(statTarget)
                val totalDisk = stat.totalBytes
                val freeDisk = stat.availableBytes
                val usedDisk = (totalDisk - freeDisk).coerceAtLeast(0L)

                var img = 0L
                var vid = 0L
                var aud = 0L
                var doc = 0L
                var apk = 0L
                var arc = 0L
                var vlt = 0L
                var imgCount = 0
                var vidCount = 0
                var audCount = 0
                var docCount = 0
                var apkCount = 0
                var arcCount = 0

                val scanRoots = linkedSetOf<File>().apply {
                    add(activeDrive)
                    add(lockerDir)
                    val drivesDir = File(SEPARATE_DRIVES_BASE_PATH)
                    if (drivesDir.exists()) add(drivesDir)
                }

                val seenPaths = HashSet<String>()
                for (root in scanRoots) {
                    if (!root.exists()) continue
                    root.walkTopDown().maxDepth(10).forEach { f ->
                        if (f.isFile && !f.name.startsWith(".") && seenPaths.add(f.absolutePath)) {
                            val len = f.length()
                            when (categorizeFile(f)) {
                                FileCategory.IMAGE -> { img += len; imgCount++ }
                                FileCategory.VIDEO -> { vid += len; vidCount++ }
                                FileCategory.AUDIO -> { aud += len; audCount++ }
                                FileCategory.APK -> { apk += len; apkCount++ }
                                FileCategory.ARCHIVE -> { arc += len; arcCount++ }
                                FileCategory.CODE_OR_TEXT, FileCategory.PDF_OR_DOC -> { doc += len; docCount++ }
                                FileCategory.ENCRYPTED_VAULT -> vlt += len
                                else -> {}
                            }
                        }
                    }
                }

                _uiState.update {
                    it.copy(
                        storageBreakdown = StorageBreakdown(
                            totalDiskBytes = totalDisk,
                            freeDiskBytes = freeDisk,
                            usedDiskBytes = usedDisk,
                            imagesBytes = img,
                            videosBytes = vid,
                            audioBytes = aud,
                            docsAndCodeBytes = doc,
                            apksBytes = apk,
                            archivesBytes = arc,
                            encryptedVaultBytes = vlt,
                            imagesCount = imgCount,
                            videosCount = vidCount,
                            audioCount = audCount,
                            docsAndCodeCount = docCount,
                            apksCount = apkCount,
                            archivesCount = arcCount
                        )
                    )
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun toEntryItem(file: File): FileEntryItem {
        val isDir = file.isDirectory
        val ext = if (isDir) "" else file.name.substringAfterLast('.', "").lowercase()
        val children = if (isDir) {
            file.list()?.count { _uiState.value.showHiddenFiles || !it.startsWith(".") } ?: 0
        } else 0
        return FileEntryItem(
            path = file.absolutePath,
            name = file.name,
            isDirectory = isDir,
            sizeBytes = if (isDir) 0L else file.length(),
            lastModified = file.lastModified(),
            extension = ext,
            category = categorizeFile(file),
            childCount = children,
            isReadable = file.canRead(),
            isWritable = file.canWrite(),
            isHidden = file.name.startsWith(".")
        )
    }

    private fun categorizeFile(file: File): FileCategory {
        if (file.isDirectory) return FileCategory.FOLDER
        val ext = file.name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "isovault", "sealed", "enc" -> FileCategory.ENCRYPTED_VAULT
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "svg" -> FileCategory.IMAGE
            "mp4", "mkv", "mov", "webm", "avi", "3gp" -> FileCategory.VIDEO
            "mp3", "m4a", "wav", "ogg", "flac", "aac", "opus" -> FileCategory.AUDIO
            "apk", "apks", "xapk", "apkm" -> FileCategory.APK
            "zip", "tar", "gz", "7z", "rar", "jar" -> FileCategory.ARCHIVE
            "txt", "md", "json", "xml", "log", "csv", "sh", "kt", "java", "py", "js", "html", "css", "ini", "conf", "properties", "yml", "yaml" -> FileCategory.CODE_OR_TEXT
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx" -> FileCategory.PDF_OR_DOC
            else -> FileCategory.OTHER
        }
    }

    // ---- File & Folder Actions -------------------------------------------------------------

    fun createNewFolder(folderName: String) {
        val clean = folderName.trim().replace("/", "_").replace("\\", "_")
        if (clean.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val target = File(_uiState.value.currentPath, clean)
            if (target.exists()) {
                _notice.value = "A folder or file named '$clean' already exists."
                return@launch
            }
            if (target.mkdirs()) {
                IsolationRuleManager.makeWorldAccessibleInVault(target)
                if (IsolationRuleManager.isVaultPath(target.absolutePath)) {
                    com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(target)
                }
                _notice.value = "Created folder '$clean'."
                refreshDirectory()
            } else {
                _notice.value = "Could not create folder '$clean'."
            }
        }
    }

    fun createNewTextFile(fileName: String, content: String) {
        val clean = fileName.trim().replace("/", "_").replace("\\", "_")
            .let { if (it.isBlank()) "untitled.txt" else if (!it.contains('.')) "$it.txt" else it }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val parentDir = File(_uiState.value.currentPath).apply { mkdirs() }
                val target = uniqueDestination(parentDir, clean)
                target.writeText(content, Charsets.UTF_8)
                IsolationRuleManager.makeWorldAccessibleInVault(target)
                if (IsolationRuleManager.isVaultPath(target.absolutePath)) {
                    com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(target)
                }
                _notice.value = "Saved ${target.name}."
                refreshDirectory()
                refreshStorageBreakdown()
            } catch (e: Exception) {
                _notice.value = "Could not create file: ${e.message}"
            }
        }
    }

    fun saveTextFileContent(path: String, newContent: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = File(path)
                file.writeText(newContent, Charsets.UTF_8)
                IsolationRuleManager.makeWorldAccessibleInVault(file)
                if (IsolationRuleManager.isVaultPath(file.absolutePath)) {
                    com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(file)
                }
                _notice.value = "Saved changes to ${file.name}."
                refreshDirectory()
                refreshStorageBreakdown()
            } catch (e: Exception) {
                _notice.value = "Could not save file: ${e.message}"
            }
        }
    }

    suspend fun readTextFileContent(path: String): String = withContext(Dispatchers.IO) {
        try {
            val file = File(path)
            if (file.length() > 2 * 1024 * 1024) {
                "File is larger than 2 MB. Showing first 64 KB:\n\n" +
                    file.inputStream().bufferedReader().use {
                        val buf = CharArray(65536)
                        val n = it.read(buf)
                        if (n > 0) String(buf, 0, n) else ""
                    }
            } else {
                file.readText(Charsets.UTF_8)
            }
        } catch (e: Exception) {
            "Unable to read file: ${e.message}"
        }
    }

    fun renameEntry(entry: FileEntryItem, newName: String) {
        val clean = newName.trim().replace("/", "_").replace("\\", "_")
        if (clean.isBlank() || clean == entry.name) return
        viewModelScope.launch(Dispatchers.IO) {
            val src = File(entry.path)
            val dst = File(src.parentFile, clean)
            if (dst.exists()) {
                _notice.value = "A file named '$clean' already exists."
                return@launch
            }
            if (src.renameTo(dst)) {
                IsolationRuleManager.makeWorldAccessibleInVault(dst)
                if (IsolationRuleManager.isVaultPath(dst.absolutePath)) {
                    com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(dst)
                }
                _notice.value = "Renamed to '$clean'."
                refreshDirectory()
            } else {
                _notice.value = "Could not rename ${entry.name}."
            }
        }
    }

    fun duplicateEntry(entry: FileEntryItem) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val src = File(entry.path)
                val parent = src.parentFile ?: return@launch
                val base = src.nameWithoutExtension
                val ext = src.extension
                val copyName = if (ext.isEmpty()) "${base}_copy" else "${base}_copy.$ext"
                val dst = uniqueDestination(parent, copyName)
                if (src.isDirectory) {
                    src.copyRecursively(dst, overwrite = false)
                } else {
                    src.copyTo(dst, overwrite = false)
                }
                IsolationRuleManager.makeWorldAccessibleInVault(dst)
                if (IsolationRuleManager.isVaultPath(dst.absolutePath)) {
                    com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(dst)
                }
                _notice.value = "Duplicated as ${dst.name}."
                refreshDirectory()
                refreshStorageBreakdown()
            } catch (e: Exception) {
                _notice.value = "Duplicate failed: ${e.message}"
            }
        }
    }

    fun deleteEntries(paths: List<String>) {
        if (paths.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var count = 0
            for (p in paths) {
                val f = File(p)
                if (f.exists() && f.deleteRecursively()) count++
            }
            _uiState.update { it.copy(selectedPaths = emptySet()) }
            _notice.value = "Deleted $count item(s)."
            refreshDirectory()
            refreshStorageBreakdown()
        }
    }

    fun importExternalUrisHere(uris: List<Uri>, fromBrowseHome: Boolean = false) {
        if (uris.isEmpty()) return
        if (com.hollow.mount.isolation.mount.EncryptedVaultManager.isEncryptedContainerLocked()) {
            _notice.value = "Encrypted Hollow Mount is locked — unlock first to import files."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            val hollowRoot = workspaceRoot.apply { mkdirs() }
            if (fromBrowseHome) {
                val customTitle = isoApp?.settingsRepository?.settings?.value?.customDriveName
                    ?.removePrefix(".")?.ifBlank { "Hollow Drive" } ?: "Hollow Drive"
                _uiState.update {
                    it.copy(
                        activeRoot = StorageRootType.WORKSPACE,
                        activeSeparateDrivePkg = null,
                        activeDriveTitle = customTitle,
                        activeCategoryFilter = null,
                        rootPath = hollowRoot.absolutePath,
                        currentPath = hollowRoot.absolutePath,
                        selectedPaths = emptySet(),
                        searchQuery = ""
                    )
                }
            }
            val baseDestDir = if (fromBrowseHome) hollowRoot else File(_uiState.value.currentPath).apply { mkdirs() }
            IsolationRuleManager.makeWorldAccessibleInVault(baseDestDir)
            var count = 0
            var lastFolderUsed: File = baseDestDir
            val resolver = ctx.contentResolver

            for (uri in uris) {
                try {
                    val resolvedName = resolveImportedFileName(resolver, uri)
                    val declaredMime = try { resolver.getType(uri) } catch (_: Throwable) { null }
                    val targetFolder = if (fromBrowseHome || baseDestDir.absolutePath == hollowRoot.absolutePath) {
                        val tempCategory = categorizeFile(File(resolvedName))
                        val subName = when {
                            tempCategory == FileCategory.IMAGE || declaredMime?.startsWith("image/") == true -> "Pictures"
                            tempCategory == FileCategory.VIDEO || declaredMime?.startsWith("video/") == true -> "Movies"
                            tempCategory == FileCategory.AUDIO || declaredMime?.startsWith("audio/") == true -> "Music"
                            else -> "Download"
                        }
                        File(hollowRoot, subName).apply { mkdirs() }
                    } else {
                        baseDestDir
                    }
                    IsolationRuleManager.makeWorldAccessibleInVault(targetFolder)
                    val initialDst = uniqueDestination(targetFolder, resolvedName)
                    resolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(initialDst).use { out -> input.copyTo(out) }
                        val finalDst = ensureExtensionMatchesHeaderIfNeeded(initialDst, declaredMime)
                        IsolationRuleManager.makeWorldAccessibleInVault(finalDst)
                        lastFolderUsed = finalDst.parentFile ?: targetFolder
                        count++
                    }
                } catch (_: Exception) {
                }
            }

            if (count > 0 && IsolationRuleManager.isVaultPath(baseDestDir.absolutePath)) {
                com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(lastFolderUsed)
            }
            _uiState.update { it.copy(isLoading = false) }
            _notice.value = "Imported $count file(s) into ${lastFolderUsed.name}."
            refreshDirectory()
            refreshStorageBreakdown()
        }
    }

    /**
     * Recursively imports an external folder selected via ActivityResultContracts.OpenDocumentTree()
     * into the current Hollow workspace directory.
     */
    fun importExternalFolderHere(treeUri: Uri, fromBrowseHome: Boolean = false) {
        if (com.hollow.mount.isolation.mount.EncryptedVaultManager.isEncryptedContainerLocked()) {
            _notice.value = "Encrypted Hollow Mount is locked — unlock first to import folders."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val hollowRoot = workspaceRoot.apply { mkdirs() }
                if (fromBrowseHome) {
                    val customTitle = isoApp?.settingsRepository?.settings?.value?.customDriveName
                        ?.removePrefix(".")?.ifBlank { "Hollow Drive" } ?: "Hollow Drive"
                    _uiState.update {
                        it.copy(
                            activeRoot = StorageRootType.WORKSPACE,
                            activeSeparateDrivePkg = null,
                            activeDriveTitle = customTitle,
                            activeCategoryFilter = null,
                            rootPath = hollowRoot.absolutePath,
                            currentPath = hollowRoot.absolutePath,
                            selectedPaths = emptySet(),
                            searchQuery = ""
                        )
                    }
                }
                val resolver = ctx.contentResolver
                val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)

                val rawFolderName = try {
                    resolver.query(
                        rootDocUri,
                        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                } catch (_: Exception) {
                    null
                } ?: treeDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Imported_Folder" }

                val cleanFolderName = rawFolderName.replace("/", "_").ifBlank { "Imported_Folder" }
                val currentDir = if (fromBrowseHome) hollowRoot else File(_uiState.value.currentPath).apply { mkdirs() }
                val targetRootDir = uniqueDestination(currentDir, cleanFolderName).apply { mkdirs() }
                IsolationRuleManager.makeWorldAccessibleInVault(targetRootDir)

                var copiedFiles = 0
                var createdDirs = 1

                fun copyTreeRecursive(parentDocId: String, destFolder: File, depth: Int) {
                    if (depth > 12) return
                    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                    val projection = arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                    )
                    resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

                        while (cursor.moveToNext()) {
                            val childDocId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                            val rawChildName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)
                                ?.replace("/", "_")
                                ?.takeIf { it.isNotBlank() }
                                ?: "item_${System.currentTimeMillis()}"
                            val mimeType = if (mimeIdx >= 0) cursor.getString(mimeIdx) else ""

                            if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                                val subDir = File(destFolder, rawChildName).apply { mkdirs() }
                                IsolationRuleManager.makeWorldAccessibleInVault(subDir)
                                createdDirs++
                                copyTreeRecursive(childDocId, subDir, depth + 1)
                            } else {
                                val extFromMime = mapMimeToExtension(mimeType)
                                val childName = if (!rawChildName.contains('.') && !extFromMime.isNullOrBlank()) {
                                    "$rawChildName.$extFromMime"
                                } else {
                                    rawChildName
                                }
                                val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childDocId)
                                val dstFile = uniqueDestination(destFolder, childName)
                                try {
                                    resolver.openInputStream(childUri)?.use { input ->
                                        FileOutputStream(dstFile).use { out -> input.copyTo(out) }
                                        val finalFile = ensureExtensionMatchesHeaderIfNeeded(dstFile, mimeType)
                                        IsolationRuleManager.makeWorldAccessibleInVault(finalFile)
                                        copiedFiles++
                                    }
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }
                }

                copyTreeRecursive(treeDocId, targetRootDir, 0)
                if (IsolationRuleManager.isVaultPath(targetRootDir.absolutePath)) {
                    com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(targetRootDir)
                }
                _uiState.update { it.copy(isLoading = false) }
                _notice.value = "Imported folder '${targetRootDir.name}' ($copiedFiles file(s), $createdDirs folder(s))."
                refreshDirectory()
                refreshStorageBreakdown()
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false) }
                _notice.value = "Folder import failed: ${e.message}"
            }
        }
    }

    fun exportFileToUri(path: String, destination: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val src = File(path)
                val out = ctx.contentResolver.openOutputStream(destination, "w")
                    ?: throw IllegalStateException("Could not open destination")
                out.use { dst ->
                    FileInputStream(src).use { input -> input.copyTo(dst) }
                }
                _notice.value = "Exported ${src.name}."
            } catch (e: Exception) {
                _notice.value = "Export failed: ${e.message}"
            }
        }
    }

    /**
     * Recursively exports one or more folders and/or files to a user-selected SAF directory tree.
     */
    fun exportEntriesToTreeUri(paths: List<String>, destinationTreeUri: Uri) {
        if (paths.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val resolver = ctx.contentResolver
                val treeDocId = DocumentsContract.getTreeDocumentId(destinationTreeUri)
                val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(destinationTreeUri, treeDocId)

                var exportedFiles = 0
                var exportedFolders = 0

                fun exportRecursively(src: File, parentDocUri: Uri) {
                    if (!src.exists()) return
                    if (src.isDirectory) {
                        val dirUri = DocumentsContract.createDocument(
                            resolver,
                            parentDocUri,
                            DocumentsContract.Document.MIME_TYPE_DIR,
                            src.name
                        ) ?: return
                        exportedFolders++
                        src.listFiles()?.forEach { child ->
                            if (!child.name.startsWith(".")) {
                                exportRecursively(child, dirUri)
                            }
                        }
                    } else if (src.isFile && src.canRead()) {
                        val fileUri = DocumentsContract.createDocument(
                            resolver,
                            parentDocUri,
                            inferMime(src.name),
                            src.name
                        ) ?: return
                        resolver.openOutputStream(fileUri, "w")?.use { out ->
                            FileInputStream(src).use { input ->
                                input.copyTo(out)
                            }
                        }
                        exportedFiles++
                    }
                }

                val sources = paths.map { File(it) }.filter { it.exists() }
                for (src in sources) {
                    exportRecursively(src, rootDocUri)
                }

                _uiState.update { it.copy(selectedPaths = emptySet(), isLoading = false) }
                _notice.value = when {
                    sources.size == 1 && sources.first().isDirectory ->
                        "Exported '${sources.first().name}' ($exportedFiles file(s))."
                    exportedFolders > 0 ->
                        "Exported $exportedFolders folder(s) & $exportedFiles file(s)."
                    else ->
                        "Exported $exportedFiles file(s)."
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false) }
                _notice.value = "Export failed: ${e.message}"
            }
        }
    }

    // ---- ZIP Compression & Extraction ------------------------------------------------------

    fun compressToZip(paths: List<String>, archiveName: String) {
        if (paths.isEmpty()) return
        val cleanArchive = archiveName.trim().replace("/", "_")
            .let { if (it.isBlank()) "Archive.zip" else if (!it.endsWith(".zip", ignoreCase = true)) "$it.zip" else it }

        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val destDir = File(_uiState.value.currentPath)
                val zipFile = uniqueDestination(destDir, cleanArchive)
                ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                    for (p in paths) {
                        val src = File(p)
                        if (src.exists()) {
                            addFileToZip(src, src.name, zos)
                        }
                    }
                }
                IsolationRuleManager.makeWorldAccessibleInVault(zipFile)
                if (IsolationRuleManager.isVaultPath(zipFile.absolutePath)) {
                    com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(zipFile)
                }
                _uiState.update { it.copy(selectedPaths = emptySet(), isLoading = false) }
                _notice.value = "Created archive ${zipFile.name} (${zipFile.length()} bytes)."
                refreshDirectory()
                refreshStorageBreakdown()
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false) }
                _notice.value = "ZIP compression failed: ${e.message}"
            }
        }
    }

    private fun addFileToZip(file: File, entryPath: String, zos: ZipOutputStream) {
        if (file.isDirectory) {
            val children = file.listFiles() ?: emptyArray()
            if (children.isEmpty()) {
                zos.putNextEntry(ZipEntry("$entryPath/"))
                zos.closeEntry()
            } else {
                for (child in children) {
                    addFileToZip(child, "$entryPath/${child.name}", zos)
                }
            }
        } else {
            BufferedInputStream(FileInputStream(file)).use { bis ->
                val entry = ZipEntry(entryPath).apply { time = file.lastModified() }
                zos.putNextEntry(entry)
                bis.copyTo(zos)
                zos.closeEntry()
            }
        }
    }

    fun extractZipArchive(zipEntryItem: FileEntryItem) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val zipFile = File(zipEntryItem.path)
                val parent = zipFile.parentFile ?: File(_uiState.value.currentPath)
                val outFolder = uniqueDestination(parent, zipFile.nameWithoutExtension.ifBlank { "Extracted" })
                outFolder.mkdirs()
                IsolationRuleManager.makeWorldAccessibleInVault(outFolder)
                var extractedCount = 0
                ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                    var entry: ZipEntry? = zis.nextEntry
                    while (entry != null) {
                        val outFile = File(outFolder, entry.name)
                        // Strict canonical Zip-Slip guard (prevents both ../ and sibling-prefix bypasses)
                        if (!IsolationRuleManager.isPathInsideRoot(outFolder, outFile)) {
                            throw SecurityException("Blocked Zip-Slip path traversal: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                            IsolationRuleManager.makeWorldAccessibleInVault(outFile)
                        } else {
                            outFile.parentFile?.mkdirs()
                            BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                                zis.copyTo(bos)
                            }
                            IsolationRuleManager.makeWorldAccessibleInVault(outFile)
                            extractedCount++
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                if (IsolationRuleManager.isVaultPath(outFolder.absolutePath)) {
                    com.hollow.mount.isolation.mount.RootStorageShield.repairVaultPermissionsBlocking(outFolder)
                }
                _uiState.update { it.copy(isLoading = false) }
                _notice.value = "Extracted $extractedCount file(s) into ${outFolder.name}/."
                refreshDirectory()
                refreshStorageBreakdown()
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false) }
                _notice.value = "Extraction failed: ${e.message}"
            }
        }
    }

    // ---- Encrypt Selected Files into AES-256 Locker ----------------------------------------

    fun encryptEntriesToLocker(paths: List<String>, shredOriginals: Boolean) {
        if (paths.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val vaultRepo = isoApp?.vaultRepository ?: return@launch
            var lockedCount = 0
            for (p in paths) {
                val f = File(p)
                if (!f.exists() || !f.isFile) continue
                val target = File(lockerDir, "${UUID.randomUUID()}.isovault")
                try {
                    var plainSize = 0L
                    FileInputStream(f).use { src ->
                        FileOutputStream(target).use { out ->
                            plainSize = AesVaultCipher.encryptStream(src, out)
                        }
                    }
                    vaultRepo.insertVaultFile(
                        VaultFileItem(
                            packageName = ctx.packageName,
                            relativePath = f.name,
                            physicalPath = target.absolutePath,
                            isEncrypted = true,
                            originalSizeBytes = plainSize,
                            encryptedSizeBytes = target.length(),
                            mimeType = inferMime(f.name),
                            lastModified = System.currentTimeMillis()
                        )
                    )
                    if (shredOriginals) {
                        com.hollow.mount.isolation.crypto.SecureShredder.shredFile(f)
                    }
                    lockedCount++
                } catch (_: Exception) {
                    target.delete()
                }
            }
            _uiState.update { it.copy(selectedPaths = emptySet()) }
            _notice.value = if (shredOriginals) {
                "Encrypted & shredded $lockedCount file(s) into Private Locker."
            } else {
                "Encrypted $lockedCount file(s) into Private Locker."
            }
            refreshDirectory()
            refreshStorageBreakdown()
        }
    }

    // ---- File Properties & Cryptographic Checksums -----------------------------------------

    suspend fun inspectProperties(entry: FileEntryItem): FilePropertiesDetail = withContext(Dispatchers.IO) {
        val file = File(entry.path)
        val r = if (file.canRead()) "r" else "-"
        val w = if (file.canWrite()) "w" else "-"
        val x = if (file.canExecute()) "x" else "-"
        val typeChar = if (file.isDirectory) "d" else "-"
        val perms = "$typeChar$r$w$x"

        var totalBytes = file.length()
        var count = 1
        var md5 = "N/A (Folder)"
        var sha256 = "N/A (Folder)"

        if (file.isDirectory) {
            count = 0
            totalBytes = 0L
            file.walkTopDown().maxDepth(10).forEach { child ->
                if (child.absolutePath != file.absolutePath) {
                    count++
                    if (child.isFile) totalBytes += child.length()
                }
            }
        } else if (file.exists() && file.canRead() && file.length() <= 50L * 1024 * 1024) {
            try {
                val md5Digest = MessageDigest.getInstance("MD5")
                val sha256Digest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(32 * 1024)
                FileInputStream(file).use { fis ->
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        md5Digest.update(buf, 0, n)
                        sha256Digest.update(buf, 0, n)
                    }
                }
                md5 = md5Digest.digest().joinToString("") { "%02x".format(it) }
                sha256 = sha256Digest.digest().joinToString("") { "%02x".format(it) }
            } catch (e: Exception) {
                md5 = "Error: ${e.message}"
                sha256 = "Error: ${e.message}"
            }
        } else {
            md5 = "Skipped (> 50 MB)"
            sha256 = "Skipped (> 50 MB)"
        }

        FilePropertiesDetail(
            name = file.name,
            absolutePath = file.absolutePath,
            isDirectory = file.isDirectory,
            sizeBytes = totalBytes,
            itemCount = count,
            lastModified = file.lastModified(),
            permissions = perms,
            mimeType = if (file.isDirectory) "inode/directory" else inferMime(file.name),
            md5 = md5,
            sha256 = sha256
        )
    }

    private fun inferMime(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4", "mkv", "mov" -> "video/mp4"
            "mp3", "m4a", "wav", "ogg" -> "audio/mpeg"
            "zip" -> "application/zip"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "pdf" -> "application/pdf"
            "md" -> "text/markdown"
            "sh" -> "application/x-sh"
            "csv" -> "text/csv"
            "txt", "log", "ini", "conf", "properties" -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    private fun uniqueDestination(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) name.substringAfterLast('.', "") else ""
        var index = 1
        while (candidate.exists()) {
            val next = if (ext.isEmpty()) "${base}_$index" else "${base}_$index.$ext"
            candidate = File(dir, next)
            index++
        }
        return candidate
    }
}
