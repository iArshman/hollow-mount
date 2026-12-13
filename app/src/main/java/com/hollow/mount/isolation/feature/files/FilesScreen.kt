package com.hollow.mount.isolation.feature.files

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.hollow.mount.isolation.util.ShareHelper
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ripple
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import com.hollow.mount.isolation.feature.gallery.GalleryScreen
import com.hollow.mount.isolation.feature.vault.VaultScreen
import com.hollow.mount.isolation.feature.vault.VaultViewModel
import com.hollow.mount.isolation.model.IsolationMode
import com.hollow.mount.isolation.ui.components.VercelScreenTopBar
import com.hollow.mount.isolation.ui.components.VercelSearchBar
import com.hollow.mount.isolation.ui.navigation.Motion
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.isolation.util.formatBytes
import com.hollow.mount.ui.m3e.LocalBottomDockClearance
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EExtendedFab
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ELoadingIndicator
import com.hollow.mount.ui.m3e.M3EMotion
import com.hollow.mount.ui.m3e.M3ESectionHeader
import com.hollow.mount.ui.m3e.M3ESkeletonList
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.m3e.m3eGroupPosition
import com.hollow.mount.ui.m3e.rememberM3EGroupedShape
import com.hollow.mount.ui.theme.JakartaFontFamily
import com.hollow.mount.ui.theme.JetBrainsMonoFontFamily as MonoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

private fun validateEntryName(raw: String): String? {
    val trimmed = raw.trim()
    return when {
        trimmed.isEmpty() -> "Name cannot be empty."
        trimmed == "." || trimmed == ".." -> "Name cannot be '.' or '..'."
        trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\u0000') ->
            "Name cannot contain slashes."
        else -> null
    }
}

private fun formatItemCount(count: Int): String = if (count == 1) "1 item" else "$count items"

private enum class GoogleFilesSubView {
    BROWSE_HOME,
    FOLDER_EXPLORER,
    GALLERY,
    SAFE_FOLDER,
    RECYCLE_BIN
}

/**
 * Clean, Google Files-inspired Browse & Storage Hub.
 */
@Composable
fun FilesScreen(
    viewModel: VaultViewModel = viewModel(factory = AppViewModelProvider.Factory),
    fmViewModel: FileManagerViewModel = viewModel(factory = AppViewModelProvider.Factory),
    initialTab: Int = 0,
    onNavigateToApps: (() -> Unit)? = null
) {
    var subView by remember {
        mutableStateOf(
            when (initialTab) {
                1 -> GoogleFilesSubView.GALLERY
                2 -> GoogleFilesSubView.SAFE_FOLDER
                else -> GoogleFilesSubView.BROWSE_HOME
            }
        )
    }
    var galleryInitialMode by remember { mutableStateOf("PHOTOS") }

    LaunchedEffect(initialTab) {
        subView = when (initialTab) {
            1 -> {
                galleryInitialMode = "PHOTOS"
                GoogleFilesSubView.GALLERY
            }
            2 -> GoogleFilesSubView.SAFE_FOLDER
            else -> GoogleFilesSubView.BROWSE_HOME
        }
    }

    LaunchedEffect(subView) {
        if (subView == GoogleFilesSubView.BROWSE_HOME) {
            fmViewModel.refreshStorageBreakdown()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("files_screen")
    ) {
        AnimatedContent(
            targetState = subView,
            transitionSpec = {
                val forward = targetState != GoogleFilesSubView.BROWSE_HOME
                Motion.sharedAxisEnter(forward) togetherWith Motion.sharedAxisExit(forward)
            },
            label = "files_subview_transition"
        ) { currentSubView ->
        when (currentSubView) {
            GoogleFilesSubView.BROWSE_HOME -> {
                GoogleFilesBrowseHome(
                    isoViewModel = viewModel,
                    fmViewModel = fmViewModel,
                    onOpenCategoryGallery = { mode ->
                        galleryInitialMode = mode
                        subView = GoogleFilesSubView.GALLERY
                    },
                    onOpenCategoryFiles = { categories, title ->
                        fmViewModel.openCategoryFilter(categories, title)
                        subView = GoogleFilesSubView.FOLDER_EXPLORER
                    },
                    onOpenSafeFolder = {
                        subView = GoogleFilesSubView.SAFE_FOLDER
                    },
                    onOpenRecycleBin = {
                        subView = GoogleFilesSubView.RECYCLE_BIN
                    },
                    onOpenFolder = { rootType, subDirName ->
                        fmViewModel.switchStorageRoot(rootType, subDirName)
                        subView = GoogleFilesSubView.FOLDER_EXPLORER
                    },
                    onOpenSeparateDrive = { pkg, name ->
                        fmViewModel.openSeparateAppDrive(pkg, name)
                        subView = GoogleFilesSubView.FOLDER_EXPLORER
                    },
                    onOpenWorkspaceAppFolder = { pkg, name ->
                        fmViewModel.openAppWorkspaceFolder(pkg, name)
                        subView = GoogleFilesSubView.FOLDER_EXPLORER
                    },
                    onOpenApps = onNavigateToApps
                )
            }
            GoogleFilesSubView.FOLDER_EXPLORER -> {
                CleanFolderExplorerView(
                    fmViewModel = fmViewModel,
                    onOpenRecycleBin = {
                        subView = GoogleFilesSubView.RECYCLE_BIN
                    },
                    onBackToBrowseHome = {
                        fmViewModel.setSearchQuery("")
                        fmViewModel.refreshStorageBreakdown()
                        subView = GoogleFilesSubView.BROWSE_HOME
                    }
                )
            }
            GoogleFilesSubView.GALLERY -> {
                GalleryScreen(
                    initialMode = galleryInitialMode,
                    onMediaChanged = { fmViewModel.refreshStorageBreakdown() },
                    onBack = {
                        fmViewModel.refreshStorageBreakdown()
                        subView = GoogleFilesSubView.BROWSE_HOME
                    }
                )
            }
            GoogleFilesSubView.SAFE_FOLDER -> {
                VaultScreen(
                    viewModel = viewModel,
                    onBack = {
                        fmViewModel.refreshStorageBreakdown()
                        subView = GoogleFilesSubView.BROWSE_HOME
                    }
                )
            }
            GoogleFilesSubView.RECYCLE_BIN -> {
                RecycleBinOverlay(
                    fmViewModel = fmViewModel,
                    onClose = {
                        fmViewModel.refreshStorageBreakdown()
                        subView = GoogleFilesSubView.BROWSE_HOME
                    }
                )
            }
        }
        }
    }
}

@Composable
private fun GoogleFilesBrowseHome(
    isoViewModel: VaultViewModel,
    fmViewModel: FileManagerViewModel,
    onOpenCategoryGallery: (String) -> Unit,
    onOpenCategoryFiles: (Set<FileCategory>, String) -> Unit,
    onOpenSafeFolder: () -> Unit,
    onOpenRecycleBin: () -> Unit,
    onOpenFolder: (StorageRootType, String?) -> Unit,
    onOpenSeparateDrive: (packageName: String, appName: String) -> Unit = { _, _ -> },
    onOpenWorkspaceAppFolder: (packageName: String, appName: String) -> Unit = { _, _ -> },
    onOpenApps: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val uiState by fmViewModel.uiState.collectAsState()
    val activeOp by fmViewModel.activeOperation.collectAsState()
    val trashItems by fmViewModel.trashItems.collectAsState()
    val vaultFiles by isoViewModel.vaultFiles.collectAsState()
    val totalEncryptedBytes by isoViewModel.totalEncryptedBytes.collectAsState()
    val notice by fmViewModel.notice.collectAsState()
    val vaultState by com.hollow.mount.isolation.mount.EncryptedVaultManager.state.collectAsState()
    val mountEpoch by com.hollow.mount.isolation.mount.RootStorageShield.mountEpoch.collectAsState()
    val breakdown = uiState.storageBreakdown
    val totalTrashBytes = remember(trashItems) { trashItems.sumOf { it.sizeBytes } }

    var searchQuery by remember { mutableStateOf("") }
    var showHomeNewMenu by remember { mutableStateOf(false) }

    LaunchedEffect(vaultState.isMounted, mountEpoch) {
        fmViewModel.refreshStorageBreakdown()
    }

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2800L)
            fmViewModel.clearNotice()
        }
    }

    val homeImportFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            fmViewModel.importExternalUrisHere(uris, fromBrowseHome = true)
            onOpenFolder(StorageRootType.WORKSPACE, null)
        }
    }

    val homeImportFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            fmViewModel.importExternalFolderHere(treeUri, fromBrowseHome = true)
            onOpenFolder(StorageRootType.WORKSPACE, null)
        }
    }

    val dockClearance = LocalBottomDockClearance.current
    val allApps by isoViewModel.allInstalledApps.collectAsState()
    val isolatedApps = remember(allApps, searchQuery) {
        val base = allApps.filter { it.isIsolated }
        if (searchQuery.isBlank()) base
        else base.filter { it.appName.contains(searchQuery.trim(), ignoreCase = true) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 900.dp)
                .fillMaxSize()
        ) {
            VercelScreenTopBar(
                title = "Files",
                subtitle = "Hollow Drive & Storage",
                onBack = onOpenApps
            )
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.Top,
                contentPadding = PaddingValues(top = 12.dp, bottom = dockClearance + 88.dp)
            ) {
                if (activeOp != null) {
                    item(key = "home_active_op") {
                        OperationProgressBanner(
                            operation = activeOp,
                            onCancel = { fmViewModel.cancelActiveOperation() },
                            modifier = Modifier.padding(bottom = 14.dp)
                        )
                    }
                }

                if (notice != null) {
                    item(key = "home_notice") {
                        NoticeWithUndoBanner(
                            message = notice,
                            canUndoTrash = uiState.lastTrashBatchId != null,
                            onUndo = { fmViewModel.undoLastTrash() },
                            onDismiss = { fmViewModel.clearNotice() },
                            modifier = Modifier.padding(bottom = 14.dp)
                        )
                    }
                }

                // 1. Inline Search Bar (submits global Explorer search on IME action or action chip without stealing focus)
                item(key = "home_search") {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 14.dp)
                    ) {
                        VercelSearchBar(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = "Search drives or press Search for all files...",
                            imeAction = ImeAction.Search,
                            onSearch = {
                                val trimmed = searchQuery.trim()
                                if (trimmed.isNotEmpty()) {
                                    fmViewModel.switchStorageRoot(StorageRootType.WORKSPACE)
                                    fmViewModel.setSearchQuery(trimmed)
                                    onOpenFolder(StorageRootType.WORKSPACE, null)
                                }
                            }
                        )
                        if (searchQuery.isNotBlank()) {
                            Surface(
                                color = scheme.primaryContainer,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        val trimmed = searchQuery.trim()
                                        fmViewModel.switchStorageRoot(StorageRootType.WORKSPACE)
                                        fmViewModel.setSearchQuery(trimmed)
                                        onOpenFolder(StorageRootType.WORKSPACE, null)
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Search,
                                            contentDescription = null,
                                            tint = scheme.onPrimaryContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Search all files for \"${searchQuery.trim()}\"",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.onPrimaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontFamily = JakartaFontFamily
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Default.ChevronRight,
                                        contentDescription = null,
                                        tint = scheme.onPrimaryContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Categories Section (Item Counts)
                item(key = "home_categories") {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 14.dp)
                    ) {
                        M3ESectionHeader(title = "Categories")

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            GoogleFilesCategoryTile(
                                title = "Images",
                                subtitle = formatItemCount(breakdown.imagesCount),
                                icon = Icons.Default.Image,
                                iconTint = scheme.onPrimaryContainer,
                                onClick = { onOpenCategoryGallery("PHOTOS") },
                                modifier = Modifier.weight(1f)
                            )
                            GoogleFilesCategoryTile(
                                title = "Videos",
                                subtitle = formatItemCount(breakdown.videosCount),
                                icon = Icons.Default.VideoFile,
                                iconTint = scheme.onPrimaryContainer,
                                onClick = { onOpenCategoryGallery("VIDEOS") },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            GoogleFilesCategoryTile(
                                title = "Audio",
                                subtitle = formatItemCount(breakdown.audioCount),
                                icon = Icons.Default.AudioFile,
                                iconTint = scheme.onPrimaryContainer,
                                onClick = { onOpenCategoryGallery("AUDIO") },
                                modifier = Modifier.weight(1f)
                            )
                            GoogleFilesCategoryTile(
                                title = "Documents",
                                subtitle = formatItemCount(breakdown.docsAndCodeCount),
                                icon = Icons.Default.Description,
                                iconTint = scheme.onPrimaryContainer,
                                onClick = {
                                    onOpenCategoryFiles(
                                        setOf(FileCategory.PDF_OR_DOC, FileCategory.CODE_OR_TEXT),
                                        "Documents"
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            GoogleFilesCategoryTile(
                                title = "Archives",
                                subtitle = formatItemCount(breakdown.archivesCount),
                                icon = Icons.Default.FolderZip,
                                iconTint = scheme.onPrimaryContainer,
                                onClick = {
                                    onOpenCategoryFiles(
                                        setOf(FileCategory.ARCHIVE),
                                        "Archives (ZIP)"
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                            GoogleFilesCategoryTile(
                                title = "APKs",
                                subtitle = formatItemCount(breakdown.apksCount),
                                icon = Icons.Default.Apps,
                                iconTint = scheme.onPrimaryContainer,
                                onClick = {
                                    onOpenCategoryFiles(
                                        setOf(FileCategory.APK),
                                        "Apps (APKs)"
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // 3. Collections Section (Safe Folder + Recycle Bin)
                item(key = "home_collections") {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 14.dp)
                    ) {
                        M3ESectionHeader(title = "Collections")

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            GoogleFilesCollectionCard(
                                title = "Safe Folder",
                                subtitle = "${formatItemCount(vaultFiles.size)} • ${formatBytes(totalEncryptedBytes)}",
                                icon = Icons.Default.Lock,
                                accent = scheme.onSurface,
                                onClick = onOpenSafeFolder,
                                modifier = Modifier.weight(1f)
                            )
                            GoogleFilesCollectionCard(
                                title = "Recycle Bin",
                                subtitle = if (trashItems.isEmpty()) "Empty" else "${formatItemCount(trashItems.size)} • ${formatBytes(totalTrashBytes)}",
                                icon = Icons.Default.Delete,
                                accent = scheme.error,
                                onClick = onOpenRecycleBin,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("card_browse_recycle_bin")
                            )
                        }
                    }
                }

                // 4. Storage Devices: Internal Storage (Hollow Drive) & Phone Storage
                item(key = "home_storage_devices") {
                    val workspaceUsedBytes = breakdown.imagesBytes +
                            breakdown.videosBytes +
                            breakdown.audioBytes +
                            breakdown.docsAndCodeBytes +
                            breakdown.archivesBytes

                    val portalSt by com.hollow.mount.isolation.mount.PortalFolderManager.status.collectAsState()
                    val workspaceFraction = if (breakdown.totalDiskBytes > 0L && workspaceUsedBytes > 0L) {
                        (workspaceUsedBytes.toFloat() / breakdown.totalDiskBytes.toFloat()).coerceIn(0.02f, 1f)
                    } else null
                    val diskUsedFraction = if (breakdown.totalDiskBytes > 0L) {
                        (breakdown.usedDiskBytes.toFloat() / breakdown.totalDiskBytes.toFloat()).coerceIn(0.02f, 0.98f)
                    } else null

                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 14.dp)
                    ) {
                        M3ESectionHeader(title = "Storage Devices")

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            GoogleFilesStorageDeviceCard(
                                title = "Hollow Drive (Isolated Storage)",
                                subtitle = "${formatBytes(workspaceUsedBytes)} • Private vault storage shared with isolated apps",
                                icon = Icons.Default.Folder,
                                progressFraction = workspaceFraction,
                                position = M3EGroupPosition.TOP,
                                onClick = { onOpenFolder(StorageRootType.WORKSPACE, null) }
                            )

                            GoogleFilesStorageDeviceCard(
                                title = "Storage Portal (Hollow_Drive/Portal)",
                                subtitle = if (portalSt.enabled) {
                                    "${portalSt.phoneVisiblePath} • Live bridge folder inside Hollow Drive"
                                } else {
                                    "Hollow_Drive/Portal • Dedicated folder shared with Phone Storage"
                                },
                                icon = Icons.Default.DriveFileMove,
                                progressFraction = null,
                                position = M3EGroupPosition.MIDDLE,
                                onClick = {
                                    onOpenFolder(
                                        StorageRootType.WORKSPACE,
                                        com.hollow.mount.isolation.mount.PortalFolderManager.PORTAL_SUBDIR_NAME
                                    )
                                }
                            )

                            GoogleFilesStorageDeviceCard(
                                title = "Phone Storage (/storage/emulated/0)",
                                subtitle = if (breakdown.totalDiskBytes > 0L) {
                                    "${formatBytes(breakdown.freeDiskBytes)} free of ${formatBytes(breakdown.totalDiskBytes)} • Browse & copy to Hollow Drive"
                                } else {
                                    "Tap to browse Phone Storage & copy to Hollow Drive"
                                },
                                icon = Icons.Default.Storage,
                                progressFraction = diskUsedFraction,
                                position = M3EGroupPosition.BOTTOM,
                                onClick = { onOpenFolder(StorageRootType.SHARED_STORAGE, null) }
                            )
                        }
                    }
                }

                // 5. Lazy-virtualized Protected App Storage section
                if (isolatedApps.isNotEmpty()) {
                    item(key = "protected_apps_header") {
                        M3ESectionHeader(
                            title = "Protected App Storage",
                            countBadge = "${isolatedApps.size}",
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    itemsIndexed(isolatedApps, key = { _, app -> "app_drive_${app.packageName}" }) { index, app ->
                        val isSeparate = app.isolationMode != IsolationMode.SHARED_WORKSPACE
                        Box(
                            modifier = Modifier.padding(
                                bottom = if (index < isolatedApps.lastIndex) 2.dp else 14.dp
                            )
                        ) {
                            GoogleFilesStorageDeviceCard(
                                title = if (isSeparate) "${app.appName} Drive" else "${app.appName} Media (Hollow Drive)",
                                subtitle = if (isSeparate) {
                                    "Dedicated isolated storage volume • Tap to explore"
                                } else {
                                    "Shared Hollow Drive folder • Tap to open ${app.appName} files"
                                },
                                icon = if (isSeparate) Icons.AutoMirrored.Filled.InsertDriveFile else Icons.Default.Folder,
                                progressFraction = null,
                                position = m3eGroupPosition(index, isolatedApps.size),
                                onClick = {
                                    if (isSeparate) {
                                        onOpenSeparateDrive(app.packageName, app.appName)
                                    } else {
                                        onOpenWorkspaceAppFolder(app.packageName, app.appName)
                                    }
                                }
                            )
                        }
                    }
                } else {
                    item(key = "protected_apps_empty") {
                        Surface(
                            color = scheme.surfaceContainerLow,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (searchQuery.isNotBlank()) {
                                    "No protected app drives match \"${searchQuery.trim()}\"."
                                } else {
                                    "All apps use unified Hollow Drive by default. Enable isolation on any app to access its files here."
                                },
                                fontSize = 13.sp,
                                color = scheme.onSurfaceVariant,
                                fontFamily = JakartaFontFamily,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                            )
                        }
                    }
                }
            }
        }

        // Material 3 Expressive "+ New" FAB on Browse Home
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = dockClearance + 16.dp)
        ) {
            M3EExtendedFab(
                text = "New",
                icon = Icons.Default.Add,
                onClick = { showHomeNewMenu = true },
                containerColor = scheme.primary,
                contentColor = scheme.onPrimary
            )

            DropdownMenu(
                expanded = showHomeNewMenu,
                onDismissRequest = { showHomeNewMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Import folder", fontFamily = JakartaFontFamily) },
                    leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                    onClick = {
                        showHomeNewMenu = false
                        homeImportFolderLauncher.launch(null)
                    }
                )
                DropdownMenuItem(
                    text = { Text("Import files", fontFamily = JakartaFontFamily) },
                    leadingIcon = { Icon(Icons.Default.UploadFile, contentDescription = null) },
                    onClick = {
                        showHomeNewMenu = false
                        homeImportFilesLauncher.launch(arrayOf("*/*"))
                    }
                )
                DropdownMenuItem(
                    text = { Text("Open Hollow workspace", fontFamily = JakartaFontFamily) },
                    leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null) },
                    onClick = {
                        showHomeNewMenu = false
                        onOpenFolder(StorageRootType.WORKSPACE, null)
                    }
                )
            }
        }
    }
}

@Composable
private fun GoogleFilesCategoryTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    M3EGroupedCard(
        position = M3EGroupPosition.SINGLE,
        outerRadius = 20.dp,
        containerColor = scheme.surface,
        onClick = onClick,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(scheme.primaryContainer)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
                Text(
                    text = subtitle,
                    fontSize = 12.5.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
            }
        }
    }
}

@Composable
private fun GoogleFilesCollectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    M3EGroupedCard(
        position = M3EGroupPosition.SINGLE,
        outerRadius = 22.dp,
        containerColor = scheme.surface,
        onClick = onClick,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.primaryContainer)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = scheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun GoogleFilesStorageDeviceCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    progressFraction: Float? = null,
    position: M3EGroupPosition = M3EGroupPosition.SINGLE,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    M3EGroupedCard(
        position = position,
        containerColor = scheme.surface,
        onClick = onClick
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.primaryContainer)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = scheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
                if (progressFraction != null) {
                    Spacer(modifier = Modifier.height(5.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(50))
                            .background(scheme.surfaceContainerHigh)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progressFraction.coerceIn(0.01f, 1f))
                                .clip(RoundedCornerShape(50))
                                .background(scheme.primary)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                } else {
                    Spacer(modifier = Modifier.height(2.dp))
                }
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CleanFolderExplorerView(
    fmViewModel: FileManagerViewModel,
    onOpenRecycleBin: () -> Unit,
    onBackToBrowseHome: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val uiState by fmViewModel.uiState.collectAsState()
    val activeOp by fmViewModel.activeOperation.collectAsState()
    val notice by fmViewModel.notice.collectAsState()

    var showSearchBar by remember { mutableStateOf(uiState.searchQuery.isNotBlank()) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showCreateMenu by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showNewNoteDialog by remember { mutableStateOf(false) }
    var showZipDialogForPaths by remember { mutableStateOf<List<String>?>(null) }
    var renameTarget by remember { mutableStateOf<FileEntryItem?>(null) }
    var deleteTargets by remember { mutableStateOf<List<String>?>(null) }
    var textEditorTarget by remember { mutableStateOf<FileEntryItem?>(null) }
    var imagePreviewTarget by remember { mutableStateOf<FileEntryItem?>(null) }
    var pdfViewerPath by remember { mutableStateOf<String?>(null) }
    var audioPlayerPath by remember { mutableStateOf<String?>(null) }
    var archiveBrowserTarget by remember { mutableStateOf<FileEntryItem?>(null) }
    var compressImageTargets by remember { mutableStateOf<List<String>?>(null) }
    var propertiesTarget by remember { mutableStateOf<FileEntryItem?>(null) }
    var exportTargetPath by remember { mutableStateOf<String?>(null) }
    var exportTreeTargets by remember { mutableStateOf<List<String>?>(null) }
    var copiedPathNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(notice, uiState.lastTrashBatchId) {
        if (notice != null) {
            delay(if (uiState.lastTrashBatchId != null) 5000L else 2800L)
            fmViewModel.clearNotice()
        }
    }

    LaunchedEffect(copiedPathNotice) {
        if (copiedPathNotice != null) {
            delay(2000L)
            copiedPathNotice = null
        }
    }

    val importFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            fmViewModel.importExternalUrisHere(uris)
        }
    }

    val importFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            fmViewModel.importExternalFolderHere(treeUri)
        }
    }

    val exportFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val path = exportTargetPath
        if (uri != null && path != null) {
            fmViewModel.exportFileToUri(path, uri)
        }
        exportTargetPath = null
    }

    val exportTreeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val targets = exportTreeTargets
        if (treeUri != null && !targets.isNullOrEmpty()) {
            fmViewModel.exportEntriesToTreeUri(targets, treeUri)
        }
        exportTreeTargets = null
    }

    val isInSubfolder = uiState.currentPath != uiState.rootPath
    BackHandler {
        when {
            pdfViewerPath != null -> pdfViewerPath = null
            audioPlayerPath != null -> audioPlayerPath = null
            archiveBrowserTarget != null -> archiveBrowserTarget = null
            textEditorTarget != null -> textEditorTarget = null
            uiState.selectedPaths.isNotEmpty() -> fmViewModel.clearSelection()
            uiState.secondarySelectedPaths.isNotEmpty() -> fmViewModel.clearSecondarySelection()
            uiState.isDualPane && uiState.activePane == 1 && fmViewModel.navigateSecondaryUp() -> Unit
            isInSubfolder -> fmViewModel.navigateUp()
            else -> onBackToBrowseHome()
        }
    }

    val dockClearance = LocalBottomDockClearance.current
    var showMultiSelectOverflow by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = if (uiState.isDualPane) 1100.dp else 900.dp)
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = if (uiState.isDualPane) 6.dp else 16.dp)
        ) {
            // Top Header or Compact 360dp-safe Multi-Select Action Bar
            if (uiState.selectedPaths.isNotEmpty() && !uiState.isDualPane) {
                Surface(
                    color = scheme.primaryContainer,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            IconButton(
                                onClick = { fmViewModel.clearSelection() },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Clear selection", tint = scheme.onPrimaryContainer)
                            }
                            Text(
                                text = "${uiState.selectedPaths.size} selected",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = scheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontFamily = JakartaFontFamily
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { fmViewModel.copySelectedToClipboard() },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = scheme.onPrimaryContainer)
                            }
                            IconButton(
                                onClick = { fmViewModel.cutSelectedToClipboard() },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.ContentCut, contentDescription = "Move", tint = scheme.onPrimaryContainer)
                            }
                            IconButton(
                                onClick = { deleteTargets = uiState.selectedPaths.toList() },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = scheme.error)
                            }
                            Box {
                                IconButton(
                                    onClick = { showMultiSelectOverflow = true },
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                ) {
                                    Icon(Icons.Default.MoreVert, contentDescription = "More actions", tint = scheme.onPrimaryContainer)
                                }
                                DropdownMenu(
                                    expanded = showMultiSelectOverflow,
                                    onDismissRequest = { showMultiSelectOverflow = false }
                                ) {
                                    if (uiState.activeRoot == StorageRootType.SHARED_STORAGE) {
                                        DropdownMenuItem(
                                            text = { Text("Copy to Hollow Drive", fontFamily = JakartaFontFamily) },
                                            leadingIcon = { Icon(Icons.Default.DriveFileMove, contentDescription = null) },
                                            onClick = {
                                                showMultiSelectOverflow = false
                                                fmViewModel.copyEntriesToHollowDrive(uiState.selectedPaths.toList(), move = false)
                                            }
                                        )
                                    }
                                    val selectedImages = uiState.entries
                                        .filter { it.path in uiState.selectedPaths && it.category == FileCategory.IMAGE }
                                        .map { it.path }
                                    if (selectedImages.isNotEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text("Compress images", fontFamily = JakartaFontFamily) },
                                            leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
                                            onClick = {
                                                showMultiSelectOverflow = false
                                                compressImageTargets = selectedImages
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Share selected", fontFamily = JakartaFontFamily) },
                                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                        onClick = {
                                            showMultiSelectOverflow = false
                                            val selectedFiles = uiState.selectedPaths
                                                .map { File(it) }
                                                .filter { it.isFile && it.exists() }
                                            if (selectedFiles.isNotEmpty()) {
                                                ShareHelper.shareMultipleFiles(context, selectedFiles)
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Export selected", fontFamily = JakartaFontFamily) },
                                        leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                                        onClick = {
                                            showMultiSelectOverflow = false
                                            exportTreeTargets = uiState.selectedPaths.toList()
                                            exportTreeLauncher.launch(null)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Compress to ZIP", fontFamily = JakartaFontFamily) },
                                        leadingIcon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                                        onClick = {
                                            showMultiSelectOverflow = false
                                            showZipDialogForPaths = uiState.selectedPaths.toList()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        M3ETonalIconButton(
                            onClick = {
                                if (isInSubfolder) fmViewModel.navigateUp() else onBackToBrowseHome()
                            },
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            size = 40.dp,
                            iconSize = 19.dp
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            val folderTitle = uiState.breadcrumbs.lastOrNull()?.label ?: uiState.activeRoot.title
                            Text(
                                text = folderTitle,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.35).sp,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontFamily = JakartaFontFamily
                            )
                            Text(
                                text = formatItemCount(uiState.entries.size),
                                fontSize = 13.sp,
                                color = scheme.onSurfaceVariant,
                                fontFamily = JakartaFontFamily
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        M3ETonalIconButton(
                            onClick = { showSearchBar = !showSearchBar },
                            icon = Icons.Default.Search,
                            contentDescription = "Search",
                            size = 38.dp,
                            iconSize = 18.dp,
                            containerColor = if (showSearchBar) scheme.primaryContainer else scheme.surfaceContainerHigh,
                            contentColor = if (showSearchBar) scheme.onPrimaryContainer else scheme.onSurface
                        )
                        M3ETonalIconButton(
                            onClick = { fmViewModel.toggleGridView() },
                            icon = if (uiState.isGridView) Icons.Default.ViewList else Icons.Default.GridView,
                            contentDescription = if (uiState.isGridView) "Switch to list view" else "Switch to grid view",
                            size = 38.dp,
                            iconSize = 18.dp
                        )
                        Box {
                            M3ETonalIconButton(
                                onClick = { showSortMenu = true },
                                icon = Icons.AutoMirrored.Filled.Sort,
                                contentDescription = "Sort & options",
                                size = 38.dp,
                                iconSize = 18.dp
                            )
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                FileSortField.entries.forEach { field ->
                                    val selected = uiState.sortField == field
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "Sort by ${field.label}" + if (selected) (if (uiState.sortAscending) " ↑" else " ↓") else "",
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                fontFamily = JakartaFontFamily
                                            )
                                        },
                                        onClick = {
                                            if (selected) fmViewModel.toggleSortDirection() else fmViewModel.setSort(field)
                                            showSortMenu = false
                                        }
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (uiState.showHiddenFiles) "Hide dot files" else "Show hidden files",
                                            fontFamily = JakartaFontFamily
                                        )
                                    },
                                    leadingIcon = { Icon(Icons.Default.Visibility, contentDescription = null) },
                                    onClick = {
                                        fmViewModel.toggleShowHiddenFiles()
                                        showSortMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Recycle Bin", fontFamily = JakartaFontFamily) },
                                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                                    onClick = {
                                        showSortMenu = false
                                        onOpenRecycleBin()
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Multi-Tab Strip & Dual-Pane Split Toggle
            ExplorerTabStrip(
                tabs = uiState.tabs,
                activeIndex = uiState.activeTabIndex,
                isDualPane = uiState.isDualPane,
                onSelectTab = { fmViewModel.switchTab(it) },
                onCloseTab = { fmViewModel.closeTab(it) },
                onNewTab = { fmViewModel.openNewTab(it) },
                onToggleDualPane = { fmViewModel.toggleDualPane() }
            )

            // Auto-Scrolling Breadcrumb Row (Single-Pane mode)
            if (!uiState.isDualPane && uiState.breadcrumbs.size > 1) {
                AutoScrollingBreadcrumbBar(
                    breadcrumbs = uiState.breadcrumbs,
                    onNavigate = { fmViewModel.navigateToPath(it) },
                    onPathCopied = { copiedPathNotice = "Copied path: $it" },
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }

            if (showSearchBar && !uiState.isDualPane) {
                VercelSearchBar(
                    value = uiState.searchQuery,
                    onValueChange = { fmViewModel.setSearchQuery(it) },
                    placeholder = "Search in folder...",
                    imeAction = ImeAction.Search,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                )
            }

            if (uiState.selectedPaths.isNotEmpty() && !uiState.isDualPane) {
                Text(
                    text = "Tip: Long-press and drag across items to select ranges.",
                    fontSize = 11.5.sp,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }

            // Live Background Operation Progress Banner
            OperationProgressBanner(
                operation = activeOp,
                onCancel = { fmViewModel.cancelActiveOperation() }
            )

            // Clipboard Paste Banner
            if (uiState.clipboardPaths.isNotEmpty()) {
                Surface(
                    color = scheme.secondaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "${uiState.clipboardPaths.size} item(s) ready to ${if (uiState.clipboardMode == ClipboardMode.COPY) "copy" else "move"}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSecondaryContainer,
                            fontFamily = JakartaFontFamily
                        )
                        Row {
                            TextButton(onClick = { fmViewModel.clearClipboard() }) {
                                Text("Cancel", fontSize = 13.sp)
                            }
                            Button(
                                onClick = { fmViewModel.pasteClipboardHere() },
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Paste here", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            NoticeWithUndoBanner(
                message = copiedPathNotice ?: notice,
                canUndoTrash = copiedPathNotice == null && uiState.lastTrashBatchId != null,
                onUndo = { fmViewModel.undoLastTrash() },
                onDismiss = {
                    copiedPathNotice = null
                    fmViewModel.clearNotice()
                }
            )

            // Dual-Pane Split View OR Single-Pane with Directional Shared-Axis Transition + Scroll Memory + Drag-to-Select
            if (uiState.isDualPane && uiState.secondaryPane != null) {
                DualPaneExplorerContent(
                    uiState = uiState,
                    fmViewModel = fmViewModel,
                    onOpenEntry = { entry, isSecondary ->
                        if (entry.isDirectory) {
                            if (isSecondary) fmViewModel.navigateSecondaryTo(entry.path)
                            else fmViewModel.navigateToPath(entry.path)
                        } else {
                            handleFileOpen(
                                entry = entry,
                                fmViewModel = fmViewModel,
                                onOpenTextEditor = { textEditorTarget = it },
                                onOpenImagePreview = { imagePreviewTarget = it },
                                onOpenVideo = { ShareHelper.openFileWithSystem(context, File(it.path)) },
                                onOpenPdf = { pdfViewerPath = it.path },
                                onOpenAudio = { audioPlayerPath = it.path },
                                onOpenArchive = { archiveBrowserTarget = it },
                                onOpenProperties = { propertiesTarget = it }
                            )
                        }
                    },
                    onPathCopied = { copiedPathNotice = "Copied path: $it" },
                    modifier = Modifier.weight(1f)
                )
            } else {
                val contentKey = uiState.itemsPath ?: uiState.currentPath
                AnimatedContent(
                    targetState = contentKey,
                    transitionSpec = {
                        Motion.sharedAxisEnter(uiState.forward) togetherWith Motion.sharedAxisExit(uiState.forward)
                    },
                    label = "folder_shared_axis",
                    modifier = Modifier.weight(1f)
                ) { folderKey ->
                    val tabId = uiState.activeTabId
                    if (uiState.isLoading && uiState.entries.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 8.dp)
                        ) {
                            M3ESkeletonList(count = 7)
                        }
                    } else if (uiState.entries.isEmpty()) {
                        val isSearchEmpty = uiState.errorMessage == null && uiState.searchQuery.isNotBlank()
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 24.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(scheme.surfaceContainerLow)
                                ) {
                                    Icon(
                                        imageVector = if (isSearchEmpty) Icons.Default.Search else Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = scheme.primary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = when {
                                        uiState.errorMessage != null -> uiState.errorMessage!!
                                        isSearchEmpty -> "No matching files"
                                        else -> "This folder is empty"
                                    },
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = JakartaFontFamily,
                                    color = scheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = when {
                                        isSearchEmpty -> "No items match \"${uiState.searchQuery.trim()}\" in this folder."
                                        else -> "Tap '+ New' below to add a folder, note, or file."
                                    },
                                    fontSize = 13.sp,
                                    color = scheme.onSurfaceVariant,
                                    fontFamily = JakartaFontFamily
                                )
                                if (isSearchEmpty) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    TextButton(
                                        onClick = { fmViewModel.setSearchQuery("") },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Text("Clear search", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    } else if (uiState.isGridView) {
                        val savedPos = remember(tabId, folderKey) { fmViewModel.scrollFor(tabId, folderKey) }
                        val gridState = rememberLazyGridState(
                            initialFirstVisibleItemIndex = savedPos.first,
                            initialFirstVisibleItemScrollOffset = savedPos.second
                        )
                        DisposableEffect(tabId, folderKey) {
                            onDispose {
                                fmViewModel.saveScroll(
                                    tabId,
                                    folderKey,
                                    gridState.firstVisibleItemIndex,
                                    gridState.firstVisibleItemScrollOffset
                                )
                            }
                        }
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Adaptive(156.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = dockClearance + 88.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .hollowDragToSelect(
                                    entries = uiState.entries,
                                    selectedPaths = uiState.selectedPaths,
                                    onSelectionChange = { fmViewModel.setSelection(it) },
                                    keyAt = { gridState.itemKeyAtOffset(it) },
                                    scrollBy = { gridState.scrollBy(it) }
                                )
                        ) {
                            items(uiState.entries, key = { it.path }) { entry ->
                                val isSelected = entry.path in uiState.selectedPaths
                                CleanFileRowCard(
                                    entry = entry,
                                    fmViewModel = fmViewModel,
                                    isGridCard = true,
                                    isSelected = isSelected,
                                    showCopyToHollowDrive = uiState.activeRoot == StorageRootType.SHARED_STORAGE,
                                    onClick = {
                                        if (uiState.selectedPaths.isNotEmpty()) {
                                            fmViewModel.toggleSelection(entry.path)
                                        } else {
                                            handleFileOpen(
                                                entry = entry,
                                                fmViewModel = fmViewModel,
                                                onOpenTextEditor = { textEditorTarget = it },
                                                onOpenImagePreview = { imagePreviewTarget = it },
                                                onOpenVideo = { ShareHelper.openFileWithSystem(context, File(it.path)) },
                                                onOpenPdf = { pdfViewerPath = it.path },
                                                onOpenAudio = { audioPlayerPath = it.path },
                                                onOpenArchive = { archiveBrowserTarget = it },
                                                onOpenProperties = { propertiesTarget = it }
                                            )
                                        }
                                    },
                                    onLongClick = { fmViewModel.toggleSelection(entry.path) },
                                    onCopyToHollowDrive = {
                                        fmViewModel.copyEntriesToHollowDrive(listOf(entry.path), move = false)
                                    },
                                    onMoveToHollowDrive = {
                                        fmViewModel.copyEntriesToHollowDrive(listOf(entry.path), move = true)
                                    },
                                    onCopy = {
                                        fmViewModel.clearSelection()
                                        fmViewModel.toggleSelection(entry.path)
                                        fmViewModel.copySelectedToClipboard()
                                    },
                                    onMove = {
                                        fmViewModel.clearSelection()
                                        fmViewModel.toggleSelection(entry.path)
                                        fmViewModel.cutSelectedToClipboard()
                                    },
                                    onRename = { renameTarget = entry },
                                    onDuplicate = { fmViewModel.duplicateEntry(entry) },
                                    onInspectProperties = { propertiesTarget = entry },
                                    onCompressZip = { showZipDialogForPaths = listOf(entry.path) },
                                    onExtractZip = { fmViewModel.extractZipArchive(entry) },
                                    onBrowseArchive = { archiveBrowserTarget = entry },
                                    onCompressImage = { compressImageTargets = listOf(entry.path) },
                                    onMoveToSafeFolder = {
                                        fmViewModel.encryptEntriesToLocker(listOf(entry.path), shredOriginals = false)
                                    },
                                    onExport = {
                                        if (entry.isDirectory) {
                                            exportTreeTargets = listOf(entry.path)
                                            exportTreeLauncher.launch(null)
                                        } else {
                                            exportTargetPath = entry.path
                                            exportFileLauncher.launch(entry.name)
                                        }
                                    },
                                    onDelete = { deleteTargets = listOf(entry.path) }
                                )
                            }
                        }
                    } else {
                        val savedPos = remember(tabId, folderKey) { fmViewModel.scrollFor(tabId, folderKey) }
                        val listState = rememberLazyListState(
                            initialFirstVisibleItemIndex = savedPos.first,
                            initialFirstVisibleItemScrollOffset = savedPos.second
                        )
                        DisposableEffect(tabId, folderKey) {
                            onDispose {
                                fmViewModel.saveScroll(
                                    tabId,
                                    folderKey,
                                    listState.firstVisibleItemIndex,
                                    listState.firstVisibleItemScrollOffset
                                )
                            }
                        }
                        LazyColumn(
                            state = listState,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            contentPadding = PaddingValues(bottom = dockClearance + 88.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .hollowDragToSelect(
                                    entries = uiState.entries,
                                    selectedPaths = uiState.selectedPaths,
                                    onSelectionChange = { fmViewModel.setSelection(it) },
                                    keyAt = { listState.itemKeyAtOffset(it) },
                                    scrollBy = { listState.scrollBy(it) }
                                )
                        ) {
                            itemsIndexed(uiState.entries, key = { _, entry -> entry.path }) { index, entry ->
                                val isSelected = entry.path in uiState.selectedPaths
                                CleanFileRowCard(
                                    entry = entry,
                                    fmViewModel = fmViewModel,
                                    isGridCard = false,
                                    isSelected = isSelected,
                                    position = m3eGroupPosition(index, uiState.entries.size),
                                    showCopyToHollowDrive = uiState.activeRoot == StorageRootType.SHARED_STORAGE,
                                    onClick = {
                                        if (uiState.selectedPaths.isNotEmpty()) {
                                            fmViewModel.toggleSelection(entry.path)
                                        } else {
                                            handleFileOpen(
                                                entry = entry,
                                                fmViewModel = fmViewModel,
                                                onOpenTextEditor = { textEditorTarget = it },
                                                onOpenImagePreview = { imagePreviewTarget = it },
                                                onOpenVideo = { ShareHelper.openFileWithSystem(context, File(it.path)) },
                                                onOpenPdf = { pdfViewerPath = it.path },
                                                onOpenAudio = { audioPlayerPath = it.path },
                                                onOpenArchive = { archiveBrowserTarget = it },
                                                onOpenProperties = { propertiesTarget = it }
                                            )
                                        }
                                    },
                                    onLongClick = { fmViewModel.toggleSelection(entry.path) },
                                    onCopyToHollowDrive = {
                                        fmViewModel.copyEntriesToHollowDrive(listOf(entry.path), move = false)
                                    },
                                    onMoveToHollowDrive = {
                                        fmViewModel.copyEntriesToHollowDrive(listOf(entry.path), move = true)
                                    },
                                    onCopy = {
                                        fmViewModel.clearSelection()
                                        fmViewModel.toggleSelection(entry.path)
                                        fmViewModel.copySelectedToClipboard()
                                    },
                                    onMove = {
                                        fmViewModel.clearSelection()
                                        fmViewModel.toggleSelection(entry.path)
                                        fmViewModel.cutSelectedToClipboard()
                                    },
                                    onRename = { renameTarget = entry },
                                    onDuplicate = { fmViewModel.duplicateEntry(entry) },
                                    onInspectProperties = { propertiesTarget = entry },
                                    onCompressZip = { showZipDialogForPaths = listOf(entry.path) },
                                    onExtractZip = { fmViewModel.extractZipArchive(entry) },
                                    onBrowseArchive = { archiveBrowserTarget = entry },
                                    onCompressImage = { compressImageTargets = listOf(entry.path) },
                                    onMoveToSafeFolder = {
                                        fmViewModel.encryptEntriesToLocker(listOf(entry.path), shredOriginals = false)
                                    },
                                    onExport = {
                                        if (entry.isDirectory) {
                                            exportTreeTargets = listOf(entry.path)
                                            exportTreeLauncher.launch(null)
                                        } else {
                                            exportTargetPath = entry.path
                                            exportFileLauncher.launch(entry.name)
                                        }
                                    },
                                    onDelete = { deleteTargets = listOf(entry.path) },
                                    modifier = Modifier.animateItem()
                                )
                            }
                        }
                    }
                }
            }
        }

        // Material 3 Expressive "+ New" FAB
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = dockClearance + 16.dp)
        ) {
            M3EExtendedFab(
                text = "New",
                icon = Icons.Default.Add,
                onClick = { showCreateMenu = true },
                containerColor = scheme.primary,
                contentColor = scheme.onPrimary
            )

            DropdownMenu(
                expanded = showCreateMenu,
                onDismissRequest = { showCreateMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text("New folder", fontFamily = JakartaFontFamily) },
                    leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                    onClick = {
                        showCreateMenu = false
                        showNewFolderDialog = true
                    }
                )
                DropdownMenuItem(
                    text = { Text("New text note", fontFamily = JakartaFontFamily) },
                    leadingIcon = { Icon(Icons.Default.NoteAdd, contentDescription = null) },
                    onClick = {
                        showCreateMenu = false
                        showNewNoteDialog = true
                    }
                )
                DropdownMenuItem(
                    text = { Text("Import files", fontFamily = JakartaFontFamily) },
                    leadingIcon = { Icon(Icons.Default.UploadFile, contentDescription = null) },
                    onClick = {
                        showCreateMenu = false
                        importFilesLauncher.launch(arrayOf("*/*"))
                    }
                )
                DropdownMenuItem(
                    text = { Text("Import folder", fontFamily = JakartaFontFamily) },
                    leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null) },
                    onClick = {
                        showCreateMenu = false
                        importFolderLauncher.launch(null)
                    }
                )
            }
        }
    }

    // Dialogs
    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        var nameError by remember { mutableStateOf<String?>(null) }
        val submitFolder = {
            val err = validateEntryName(folderName)
            if (err != null) {
                nameError = err
            } else {
                fmViewModel.createNewFolder(folderName.trim())
                showNewFolderDialog = false
            }
        }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = { Text("New folder", fontWeight = FontWeight.Bold, fontFamily = JakartaFontFamily) },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it; nameError = null },
                    label = { Text("Folder name", fontFamily = JakartaFontFamily) },
                    isError = nameError != null,
                    supportingText = nameError?.let { msg -> { Text(msg, fontFamily = JakartaFontFamily) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitFolder() }),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                M3EButton(onClick = submitFolder) {
                    Text("Create", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showNewFolderDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    if (showNewNoteDialog) {
        var fileName by remember { mutableStateOf("Note.txt") }
        var content by remember { mutableStateOf("") }
        var nameError by remember { mutableStateOf<String?>(null) }
        val submitNote = {
            val err = validateEntryName(fileName)
            if (err != null) {
                nameError = err
            } else {
                fmViewModel.createNewTextFile(fileName.trim(), content)
                showNewNoteDialog = false
            }
        }
        AlertDialog(
            onDismissRequest = { showNewNoteDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = { Text("New text note", fontWeight = FontWeight.Bold, fontFamily = JakartaFontFamily) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it; nameError = null },
                        label = { Text("File name", fontFamily = JakartaFontFamily) },
                        isError = nameError != null,
                        supportingText = nameError?.let { msg -> { Text(msg, fontFamily = JakartaFontFamily) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = content,
                        onValueChange = { content = it },
                        label = { Text("Content", fontFamily = JakartaFontFamily) },
                        minLines = 4,
                        maxLines = 8,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                M3EButton(onClick = submitNote) {
                    Text("Save", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showNewNoteDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    renameTarget?.let { target ->
        var newName by remember(target.path) { mutableStateOf(target.name) }
        var nameError by remember(target.path) { mutableStateOf<String?>(null) }
        val submitRename = {
            val err = validateEntryName(newName)
            if (err != null) {
                nameError = err
            } else {
                fmViewModel.renameEntry(target, newName.trim())
                renameTarget = null
            }
        }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = { Text("Rename", fontWeight = FontWeight.Bold, fontFamily = JakartaFontFamily) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it; nameError = null },
                    isError = nameError != null,
                    supportingText = nameError?.let { msg -> { Text(msg, fontFamily = JakartaFontFamily) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitRename() }),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                M3EButton(onClick = submitRename) {
                    Text("Rename", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameTarget = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    showZipDialogForPaths?.let { paths ->
        var zipName by remember { mutableStateOf("Archive.zip") }
        var zipError by remember { mutableStateOf<String?>(null) }
        val submitZip = {
            val err = validateEntryName(zipName)
            if (err != null) {
                zipError = err
            } else {
                fmViewModel.compressToZip(paths, zipName.trim())
                showZipDialogForPaths = null
            }
        }
        AlertDialog(
            onDismissRequest = { showZipDialogForPaths = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = { Text("Compress to ZIP", fontWeight = FontWeight.Bold, fontFamily = JakartaFontFamily) },
            text = {
                OutlinedTextField(
                    value = zipName,
                    onValueChange = { zipName = it; zipError = null },
                    label = { Text("Archive name", fontFamily = JakartaFontFamily) },
                    isError = zipError != null,
                    supportingText = zipError?.let { msg -> { Text(msg, fontFamily = JakartaFontFamily) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitZip() }),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                M3EButton(onClick = submitZip) {
                    Text("Compress", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showZipDialogForPaths = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    deleteTargets?.let { paths ->
        AlertDialog(
            onDismissRequest = { deleteTargets = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = { Text("Delete ${paths.size} item(s)?", fontWeight = FontWeight.Bold, fontFamily = JakartaFontFamily) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Move ${paths.size} item(s) to Recycle Bin (restorable for 30 days), or permanently erase them now?",
                        fontFamily = JakartaFontFamily
                    )
                    TextButton(
                        onClick = {
                            fmViewModel.deleteEntries(paths)
                            deleteTargets = null
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            text = "Delete permanently instead",
                            color = scheme.error,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            },
            confirmButton = {
                M3EButton(
                    onClick = {
                        fmViewModel.moveEntriesToTrash(paths)
                        deleteTargets = null
                    }
                ) {
                    Text("Move to Bin", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteTargets = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    compressImageTargets?.let { paths ->
        ImageCompressDialog(
            imagePaths = paths,
            onConfirm = { config ->
                fmViewModel.compressImages(paths, config)
                compressImageTargets = null
            },
            onDismiss = { compressImageTargets = null }
        )
    }

    // Full-Screen Built-In Viewers & In-Archive Browser Overlays
    textEditorTarget?.let { target ->
        UpgradedTextViewerOverlay(
            entry = target,
            fmViewModel = fmViewModel,
            onClose = { textEditorTarget = null }
        )
    }

    pdfViewerPath?.let { path ->
        BuiltInPdfViewerOverlay(
            filePath = path,
            onClose = { pdfViewerPath = null }
        )
    }

    audioPlayerPath?.let { path ->
        val siblings = remember(uiState.entries, path) {
            uiState.entries.filter { it.category == FileCategory.AUDIO }.map { it.path }
        }
        BuiltInAudioPlayerOverlay(
            initialFilePath = path,
            siblingAudioPaths = siblings,
            onClose = { audioPlayerPath = null }
        )
    }

    archiveBrowserTarget?.let { archive ->
        ArchiveBrowserOverlay(
            archiveEntry = archive,
            onExtractAll = { fmViewModel.extractZipArchive(archive) },
            onPreviewExtractedFile = { cachedFile ->
                val ext = cachedFile.extension.lowercase()
                when {
                    ext == "pdf" -> pdfViewerPath = cachedFile.absolutePath
                    ext in setOf("mp3", "m4a", "wav", "ogg", "flac", "aac", "opus") -> audioPlayerPath = cachedFile.absolutePath
                    ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic") -> {
                        imagePreviewTarget = FileEntryItem(
                            path = cachedFile.absolutePath,
                            name = cachedFile.name,
                            isDirectory = false,
                            sizeBytes = cachedFile.length(),
                            lastModified = cachedFile.lastModified(),
                            extension = ext,
                            category = FileCategory.IMAGE
                        )
                    }
                    ext in setOf("txt", "md", "json", "xml", "log", "csv", "sh", "kt", "java", "py", "js", "html", "css", "ini", "conf", "properties", "yml", "yaml") -> {
                        textEditorTarget = FileEntryItem(
                            path = cachedFile.absolutePath,
                            name = cachedFile.name,
                            isDirectory = false,
                            sizeBytes = cachedFile.length(),
                            lastModified = cachedFile.lastModified(),
                            extension = ext,
                            category = FileCategory.CODE_OR_TEXT
                        )
                    }
                    else -> ShareHelper.openFileWithSystem(context, cachedFile)
                }
            },
            onClose = { archiveBrowserTarget = null }
        )
    }

    imagePreviewTarget?.let { target ->
        val previewState by produceState<Pair<Boolean, ImageBitmap?>>(initialValue = false to null, target.path) {
            val loaded = withContext(Dispatchers.IO) {
                com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(File(target.path))
                fmViewModel.loadEntryThumbnail(target, maxSidePx = 1024)?.asImageBitmap()
                    ?: try {
                        BitmapFactory.decodeFile(target.path)?.asImageBitmap()
                    } catch (_: Throwable) { null }
            }
            value = true to loaded
        }
        AlertDialog(
            onDismissRequest = { imagePreviewTarget = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = {
                Column {
                    Text(target.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, fontFamily = JakartaFontFamily)
                    Text(
                        text = "${formatBytes(target.sizeBytes)} • ${target.extension.uppercase()}",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = MonoFontFamily
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp, max = 280.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(scheme.surfaceContainerLow)
                    ) {
                        val (isLoaded, image) = previewState
                        if (image != null) {
                            Image(
                                bitmap = image,
                                contentDescription = target.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else if (!isLoaded) {
                            M3ELoadingIndicator(size = 40.dp)
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(16.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Image,
                                    contentDescription = null,
                                    tint = scheme.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = "Preview unavailable — use Open with below",
                                    fontSize = 12.5.sp,
                                    color = scheme.onSurfaceVariant,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                ShareHelper.openFileWithSystem(context, File(target.path))
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open with", fontSize = 12.sp, fontFamily = JakartaFontFamily)
                        }
                        OutlinedButton(
                            onClick = {
                                ShareHelper.shareFile(context, File(target.path))
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Share", fontSize = 12.sp, fontFamily = JakartaFontFamily)
                        }
                    }
                }
            },
            confirmButton = {
                if (uiState.activeRoot == StorageRootType.SHARED_STORAGE) {
                    M3EButton(
                        onClick = {
                            fmViewModel.copyEntriesToHollowDrive(listOf(target.path), move = false)
                            imagePreviewTarget = null
                        }
                    ) {
                        Icon(Icons.Default.DriveFileMove, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy to Hollow Drive", fontFamily = JakartaFontFamily)
                    }
                } else {
                    M3EButton(
                        onClick = {
                            fmViewModel.encryptEntriesToLocker(listOf(target.path), shredOriginals = false)
                            imagePreviewTarget = null
                        }
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Move to Safe Folder", fontFamily = JakartaFontFamily)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { imagePreviewTarget = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Close", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    propertiesTarget?.let { target ->
        val props by produceState<FilePropertiesDetail?>(initialValue = null, target.path) {
            value = fmViewModel.inspectProperties(target)
        }
        val thumbBmp by produceState<ImageBitmap?>(initialValue = null, target.path) {
            if (target.category == FileCategory.VIDEO || target.category == FileCategory.IMAGE || target.category == FileCategory.APK) {
                value = fmViewModel.loadEntryThumbnail(target, maxSidePx = 512)?.asImageBitmap()
            }
        }
        AlertDialog(
            onDismissRequest = { propertiesTarget = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = {
                Text(
                    text = target.name,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    thumbBmp?.let { bmp ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 100.dp, max = 160.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(scheme.surfaceContainerLow)
                                .clickable {
                                    if (!target.isDirectory) {
                                        ShareHelper.openFileWithSystem(context, File(target.path))
                                    }
                                }
                        ) {
                            Image(
                                bitmap = bmp,
                                contentDescription = target.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (target.category == FileCategory.VIDEO) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.65f),
                                    shape = CircleShape,
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = "Play",
                                            tint = Color.White,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val details = props
                    if (details == null) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp)
                        ) {
                            M3ELoadingIndicator(size = 36.dp)
                        }
                    } else {
                        Surface(
                            color = scheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                PropertyInfoRow("Type", details.mimeType)
                                PropertyInfoRow("Size", formatBytes(details.sizeBytes))
                                PropertyInfoRow("Mode", details.permissions)
                                PropertyInfoRow("Path", details.absolutePath)
                                if (!details.isDirectory) {
                                    PropertyInfoRow("MD5", details.md5)
                                    PropertyInfoRow("SHA-256", details.sha256)
                                } else {
                                    PropertyInfoRow("Items", "${details.itemCount} total items")
                                }
                            }
                        }
                    }

                    if (!target.isDirectory) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    ShareHelper.openFileWithSystem(context, File(target.path))
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (target.category == FileCategory.VIDEO || target.category == FileCategory.AUDIO) "Play" else "Open with",
                                    fontSize = 12.sp,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    ShareHelper.shareFile(context, File(target.path))
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Share", fontSize = 12.sp, fontFamily = JakartaFontFamily)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (uiState.activeRoot == StorageRootType.SHARED_STORAGE) {
                    M3EButton(
                        onClick = {
                            fmViewModel.copyEntriesToHollowDrive(listOf(target.path), move = false)
                            propertiesTarget = null
                        }
                    ) {
                        Icon(Icons.Default.DriveFileMove, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy to Hollow Drive", fontFamily = JakartaFontFamily)
                    }
                } else if (!target.isDirectory) {
                    M3EButton(
                        onClick = {
                            ShareHelper.openFileWithSystem(context, File(target.path))
                            propertiesTarget = null
                        }
                    ) {
                        Text("Open", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { propertiesTarget = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Close", fontFamily = JakartaFontFamily)
                }
            }
        )
    }
}

@Composable
private fun PropertyInfoRow(label: String, value: String) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurfaceVariant,
            fontFamily = JakartaFontFamily
        )
        Text(
            text = value,
            fontSize = 13.sp,
            color = scheme.onSurface,
            fontFamily = MonoFontFamily,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun handleFileOpen(
    entry: FileEntryItem,
    fmViewModel: FileManagerViewModel,
    onOpenTextEditor: (FileEntryItem) -> Unit,
    onOpenImagePreview: (FileEntryItem) -> Unit,
    onOpenVideo: (FileEntryItem) -> Unit,
    onOpenPdf: (FileEntryItem) -> Unit,
    onOpenAudio: (FileEntryItem) -> Unit,
    onOpenArchive: (FileEntryItem) -> Unit,
    onOpenProperties: (FileEntryItem) -> Unit
) {
    when {
        entry.isDirectory -> fmViewModel.navigateToPath(entry.path)
        entry.category == FileCategory.IMAGE -> onOpenImagePreview(entry)
        entry.category == FileCategory.VIDEO -> onOpenVideo(entry)
        entry.category == FileCategory.PDF_OR_DOC && entry.extension == "pdf" -> onOpenPdf(entry)
        entry.category == FileCategory.AUDIO -> onOpenAudio(entry)
        entry.category == FileCategory.CODE_OR_TEXT -> onOpenTextEditor(entry)
        entry.extension in setOf("zip", "jar") -> onOpenArchive(entry)
        else -> onOpenProperties(entry)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CleanFileRowCard(
    entry: FileEntryItem,
    fmViewModel: FileManagerViewModel,
    isGridCard: Boolean = false,
    isSelected: Boolean,
    position: M3EGroupPosition = M3EGroupPosition.SINGLE,
    showCopyToHollowDrive: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCopyToHollowDrive: () -> Unit = {},
    onMoveToHollowDrive: () -> Unit = {},
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit = {},
    onInspectProperties: () -> Unit = {},
    onCompressZip: () -> Unit,
    onExtractZip: () -> Unit,
    onBrowseArchive: () -> Unit = {},
    onCompressImage: () -> Unit = {},
    onMoveToSafeFolder: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    var showMenu by remember { mutableStateOf(false) }

    val (icon, tint) = when {
        entry.isDirectory -> Icons.Default.Folder to scheme.primary
        entry.category == FileCategory.IMAGE -> Icons.Default.Image to scheme.tertiary
        entry.category == FileCategory.VIDEO -> Icons.Default.VideoFile to scheme.secondary
        entry.category == FileCategory.AUDIO -> Icons.Default.AudioFile to scheme.primary
        entry.category == FileCategory.APK -> Icons.Default.Apps to scheme.primary
        entry.category == FileCategory.ARCHIVE -> Icons.Default.FolderZip to scheme.secondary
        entry.category == FileCategory.CODE_OR_TEXT || entry.category == FileCategory.PDF_OR_DOC ->
            Icons.Default.Description to scheme.onSurfaceVariant
        else -> Icons.AutoMirrored.Filled.InsertDriveFile to scheme.onSurfaceVariant
    }

    val maxSide = if (isGridCard) 320 else 160
    val shouldLoadThumb = remember(entry.path, entry.category, entry.extension) {
        FileThumbnailEngine.shouldLoadThumbnail(entry)
    }
    val initialThumb = remember(entry.path, entry.lastModified, maxSide) {
        if (shouldLoadThumb) FileThumbnailEngine.peekMemory(entry, maxSide)?.asImageBitmap() else null
    }
    val thumbBitmap by produceState<ImageBitmap?>(initialValue = initialThumb, entry.path, entry.lastModified, maxSide) {
        if (shouldLoadThumb && value == null) {
            value = fmViewModel.loadEntryThumbnail(entry, maxSidePx = maxSide)?.asImageBitmap()
        }
    }

    val dateStr = remember(entry.lastModified) {
        if (entry.lastModified > 0L) {
            DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(entry.lastModified))
        } else ""
    }
    val metaText = if (entry.isDirectory) {
        if (entry.childCount >= 0) "${entry.childCount} items • $dateStr" else "Folder • $dateStr"
    } else {
        "${formatBytes(entry.sizeBytes)} • $dateStr"
    }

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val cardShape = rememberM3EGroupedShape(
        position = if (isGridCard) M3EGroupPosition.SINGLE else position,
        pressed = pressed,
        outerRadius = if (isGridCard) 20.dp else 22.dp
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else if (isSelected) 0.992f else 1f,
        animationSpec = M3EMotion.spatialFloatFast,
        label = "file_row_scale"
    )
    val surfaceBg by animateColorAsState(
        targetValue = if (isSelected) scheme.primaryContainer.copy(alpha = 0.50f) else scheme.surface,
        animationSpec = M3EMotion.fastEffects(),
        label = "file_row_bg"
    )

    Surface(
        color = surfaceBg,
        shape = cardShape,
        border = if (isSelected) BorderStroke(1.2.dp, scheme.primary) else null,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(cardShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        if (isGridCard) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(112.dp)
                        .background(tint.copy(alpha = 0.10f))
                ) {
                    val bmp = thumbBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = entry.name,
                            contentScale = if (entry.category == FileCategory.APK) ContentScale.Fit else ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    if (entry.category == FileCategory.VIDEO) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.6f),
                            shape = CircleShape,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    if (isSelected) {
                        Surface(
                            color = scheme.primary,
                            shape = CircleShape,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .size(24.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = scheme.onPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = JakartaFontFamily
                        )
                        Text(
                            text = metaText,
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = MonoFontFamily
                        )
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Options",
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        FileItemOverflowMenu(
                            expanded = showMenu,
                            onDismiss = { showMenu = false },
                            entry = entry,
                            showCopyToHollowDrive = showCopyToHollowDrive,
                            onCopyToHollowDrive = onCopyToHollowDrive,
                            onMoveToHollowDrive = onMoveToHollowDrive,
                            onOpenWith = { ShareHelper.openFileWithSystem(context, File(entry.path)) },
                            onShare = { ShareHelper.shareFile(context, File(entry.path)) },
                            onMoveToSafeFolder = onMoveToSafeFolder,
                            onCopy = onCopy,
                            onMove = onMove,
                            onDuplicate = onDuplicate,
                            onRename = onRename,
                            onBrowseArchive = onBrowseArchive,
                            onExtractZip = onExtractZip,
                            onCompressZip = onCompressZip,
                            onCompressImage = onCompressImage,
                            onExport = onExport,
                            onInspectProperties = onInspectProperties,
                            onDelete = onDelete
                        )
                    }
                }
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(tint.copy(alpha = 0.12f))
                ) {
                    val bmp = thumbBitmap
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    } else if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = entry.name,
                            contentScale = if (entry.category == FileCategory.APK) ContentScale.Fit else ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (entry.category == FileCategory.VIDEO) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.55f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    } else {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.name,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = metaText,
                        fontSize = 12.5.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = MonoFontFamily
                    )
                }

                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Options",
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    FileItemOverflowMenu(
                        expanded = showMenu,
                        onDismiss = { showMenu = false },
                        entry = entry,
                        showCopyToHollowDrive = showCopyToHollowDrive,
                        onCopyToHollowDrive = onCopyToHollowDrive,
                        onMoveToHollowDrive = onMoveToHollowDrive,
                        onOpenWith = { ShareHelper.openFileWithSystem(context, File(entry.path)) },
                        onShare = { ShareHelper.shareFile(context, File(entry.path)) },
                        onMoveToSafeFolder = onMoveToSafeFolder,
                        onCopy = onCopy,
                        onMove = onMove,
                        onDuplicate = onDuplicate,
                        onRename = onRename,
                        onBrowseArchive = onBrowseArchive,
                        onExtractZip = onExtractZip,
                        onCompressZip = onCompressZip,
                        onCompressImage = onCompressImage,
                        onExport = onExport,
                        onInspectProperties = onInspectProperties,
                        onDelete = onDelete
                    )
                }
            }
        }
    }
}

@Composable
private fun FileItemOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    entry: FileEntryItem,
    showCopyToHollowDrive: Boolean,
    onCopyToHollowDrive: () -> Unit,
    onMoveToHollowDrive: () -> Unit,
    onOpenWith: () -> Unit,
    onShare: () -> Unit,
    onMoveToSafeFolder: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onDuplicate: () -> Unit,
    onRename: () -> Unit,
    onBrowseArchive: () -> Unit = {},
    onExtractZip: () -> Unit,
    onCompressZip: () -> Unit,
    onCompressImage: () -> Unit = {},
    onExport: () -> Unit,
    onInspectProperties: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss
    ) {
        if (showCopyToHollowDrive) {
            DropdownMenuItem(
                text = { Text("Copy to Hollow Drive", fontWeight = FontWeight.SemiBold, fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.DriveFileMove, contentDescription = null, tint = scheme.primary) },
                onClick = {
                    onDismiss()
                    onCopyToHollowDrive()
                }
            )
            DropdownMenuItem(
                text = { Text("Move to Hollow Drive", fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onMoveToHollowDrive()
                }
            )
            HorizontalDivider()
        }
        if (!entry.isDirectory) {
            DropdownMenuItem(
                text = { Text("Open with...", fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.OpenInNew, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onOpenWith()
                }
            )
            DropdownMenuItem(
                text = { Text("Move to Safe Folder", fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onMoveToSafeFolder()
                }
            )
        }
        DropdownMenuItem(
            text = { Text("Copy", fontFamily = JakartaFontFamily) },
            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
            onClick = {
                onDismiss()
                onCopy()
            }
        )
        DropdownMenuItem(
            text = { Text("Move", fontFamily = JakartaFontFamily) },
            leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
            onClick = {
                onDismiss()
                onMove()
            }
        )
        DropdownMenuItem(
            text = { Text("Duplicate", fontFamily = JakartaFontFamily) },
            leadingIcon = { Icon(Icons.Default.FileCopy, contentDescription = null) },
            onClick = {
                onDismiss()
                onDuplicate()
            }
        )
        DropdownMenuItem(
            text = { Text("Rename", fontFamily = JakartaFontFamily) },
            leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
            onClick = {
                onDismiss()
                onRename()
            }
        )
        if (entry.extension in setOf("zip", "jar")) {
            DropdownMenuItem(
                text = { Text("Browse archive", fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onBrowseArchive()
                }
            )
            DropdownMenuItem(
                text = { Text("Extract ZIP here", fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.Unarchive, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onExtractZip()
                }
            )
        } else {
            DropdownMenuItem(
                text = { Text("Compress to ZIP", fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onCompressZip()
                }
            )
        }
        if (entry.category == FileCategory.IMAGE) {
            DropdownMenuItem(
                text = { Text("Compress / Convert image", fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onCompressImage()
                }
            )
        }
        if (!entry.isDirectory) {
            DropdownMenuItem(
                text = { Text("Share", fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onShare()
                }
            )
            DropdownMenuItem(
                text = { Text("Export file", fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onExport()
                }
            )
        } else {
            DropdownMenuItem(
                text = { Text("Export folder", fontFamily = JakartaFontFamily) },
                leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onExport()
                }
            )
        }
        DropdownMenuItem(
            text = { Text("Properties & Checksums", fontFamily = JakartaFontFamily) },
            leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
            onClick = {
                onDismiss()
                onInspectProperties()
            }
        )
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("Delete", color = scheme.error, fontFamily = JakartaFontFamily) },
            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = scheme.error) },
            onClick = {
                onDismiss()
                onDelete()
            }
        )
    }
}

