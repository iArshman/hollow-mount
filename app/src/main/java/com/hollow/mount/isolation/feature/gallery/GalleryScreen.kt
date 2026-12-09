package com.hollow.mount.isolation.feature.gallery

import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhotoAlbum
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hollow.mount.isolation.feature.files.BuiltInAudioPlayerOverlay
import com.hollow.mount.isolation.feature.files.ImageCompressDialog
import com.hollow.mount.isolation.feature.files.NoticeWithUndoBanner
import com.hollow.mount.isolation.feature.files.itemKeyAtOffset
import com.hollow.mount.isolation.mount.FileKind
import com.hollow.mount.isolation.ui.components.VercelSearchBar
import com.hollow.mount.isolation.ui.viewmodel.AppViewModelProvider
import com.hollow.mount.isolation.util.ShareHelper
import com.hollow.mount.isolation.util.formatBytes
import com.hollow.mount.ui.m3e.LocalBottomDockClearance
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EConnectedButtonGroup
import com.hollow.mount.ui.m3e.M3EExtendedFab
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3ELoadingIndicator
import com.hollow.mount.ui.m3e.M3EMotion
import com.hollow.mount.ui.m3e.M3ESkeletonList
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.theme.JakartaFontFamily
import com.hollow.mount.ui.theme.JetBrainsMonoFontFamily as MonoFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(
    gallery: GalleryViewModel = viewModel(factory = AppViewModelProvider.Factory),
    initialMode: String = "PHOTOS", // "PHOTOS", "VIDEOS", "AUDIO", "STARRED", "ALBUMS"
    onMediaChanged: () -> Unit = {},
    onBack: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val proState by gallery.proState.collectAsState()
    val notice by gallery.notice.collectAsState()

    var activePill by remember { mutableStateOf(initialMode) }
    var activeLightboxItem by remember { mutableStateOf<GalleryMediaItem?>(null) }
    var activeAudioPath by remember { mutableStateOf<String?>(null) }
    var showCreateAlbumDialog by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showCompressDialog by remember { mutableStateOf(false) }
    var exportTargetMedia by remember { mutableStateOf<GalleryMediaItem?>(null) }

    val gridState = rememberLazyGridState()
    val totalBytes = remember(proState.items) { proState.items.sumOf { it.sizeBytes } }

    LaunchedEffect(notice) {
        if (notice != null) {
            delay(3600L)
            gallery.clearNotice()
        }
    }

    LaunchedEffect(proState.items.size) {
        onMediaChanged()
    }

    LaunchedEffect(initialMode) {
        activePill = initialMode
        when (initialMode) {
            "VIDEOS" -> {
                gallery.setSourceTab(GallerySourceTab.WORKSPACE_ALBUMS)
                gallery.setLayoutMode(GalleryLayoutMode.TIMELINE)
                gallery.setMediaFilter(MediaFilterKind.VIDEO)
            }
            "AUDIO" -> {
                gallery.setSourceTab(GallerySourceTab.WORKSPACE_ALBUMS)
                gallery.setLayoutMode(GalleryLayoutMode.TIMELINE)
                gallery.setMediaFilter(MediaFilterKind.AUDIO)
            }
            "STARRED" -> {
                gallery.setSourceTab(GallerySourceTab.WORKSPACE_ALBUMS)
                gallery.setLayoutMode(GalleryLayoutMode.FAVORITES)
                gallery.setMediaFilter(MediaFilterKind.ALL)
            }
            "ALBUMS" -> {
                gallery.setSourceTab(GallerySourceTab.WORKSPACE_ALBUMS)
                gallery.setLayoutMode(GalleryLayoutMode.ALBUMS)
                gallery.setMediaFilter(MediaFilterKind.ALL)
            }
            else -> {
                gallery.setSourceTab(GallerySourceTab.WORKSPACE_ALBUMS)
                gallery.setLayoutMode(GalleryLayoutMode.TIMELINE)
                gallery.setMediaFilter(MediaFilterKind.ALL)
            }
        }
    }

    val importMimeTypes = remember(initialMode, proState.mediaFilter) {
        when {
            initialMode == "VIDEOS" || proState.mediaFilter == MediaFilterKind.VIDEO -> arrayOf("video/*")
            initialMode == "AUDIO" || proState.mediaFilter == MediaFilterKind.AUDIO -> arrayOf("audio/*")
            else -> arrayOf("image/*", "video/*")
        }
    }

    val importMediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            gallery.importUrisToGallery(
                uris = uris,
                targetAlbum = proState.activeAlbum,
                onCompleted = onMediaChanged
            )
        }
    }

    val exportMediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val item = exportTargetMedia
        if (uri != null && item != null) {
            gallery.exportMediaItem(item, uri)
        }
        exportTargetMedia = null
    }

    BackHandler(
        enabled = activeAudioPath != null ||
            activeLightboxItem != null ||
            proState.selectedIds.isNotEmpty() ||
            proState.activeAlbum != null ||
            onBack != null
    ) {
        when {
            activeAudioPath != null -> activeAudioPath = null
            activeLightboxItem != null -> activeLightboxItem = null
            proState.selectedIds.isNotEmpty() -> gallery.clearSelection()
            proState.activeAlbum != null -> {
                gallery.selectAlbum(null)
                gallery.setLayoutMode(GalleryLayoutMode.ALBUMS)
                activePill = "ALBUMS"
            }
            onBack != null -> onBack()
        }
    }

    val dockClearance = LocalBottomDockClearance.current
    var showMultiSelectOverflow by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("gallery_screen")
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 960.dp)
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            // Header Row or Compact Multi-Select Action Bar
            if (proState.selectedIds.isNotEmpty()) {
                val selectedLocalImages = remember(proState.items, proState.selectedIds) {
                    proState.items.filter {
                        it.id in proState.selectedIds &&
                            it.kind == FileKind.IMAGE &&
                            it.localFile != null
                    }
                }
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
                                onClick = { gallery.clearSelection() },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Clear selection", tint = scheme.onPrimaryContainer)
                            }
                            Text(
                                text = "${proState.selectedIds.size} selected",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = scheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontFamily = JakartaFontFamily
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = {
                                    if (proState.selectedIds.size == proState.items.size) {
                                        gallery.clearSelection()
                                    } else {
                                        gallery.selectAllItems()
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = if (proState.selectedIds.size == proState.items.size) "None" else "All",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = scheme.onPrimaryContainer,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                            IconButton(
                                onClick = {
                                    gallery.batchLockSelectedToVault()
                                    onMediaChanged()
                                },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "Move to Safe Folder",
                                    tint = scheme.onPrimaryContainer
                                )
                            }
                            IconButton(
                                onClick = { showDeleteConfirmDialog = true },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete",
                                    tint = scheme.error
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { showMultiSelectOverflow = true },
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = "More actions",
                                        tint = scheme.onPrimaryContainer
                                    )
                                }
                                DropdownMenu(
                                    expanded = showMultiSelectOverflow,
                                    onDismissRequest = { showMultiSelectOverflow = false }
                                ) {
                                    if (selectedLocalImages.isNotEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text("Compress / Convert Images", fontFamily = JakartaFontFamily) },
                                            leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
                                            onClick = {
                                                showMultiSelectOverflow = false
                                                showCompressDialog = true
                                            },
                                            modifier = Modifier.testTag("btn_gallery_compress_selected")
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Share selected", fontFamily = JakartaFontFamily) },
                                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                        onClick = {
                                            showMultiSelectOverflow = false
                                            val selectedFiles = proState.items
                                                .filter { it.id in proState.selectedIds }
                                                .mapNotNull { it.localFile }
                                            if (selectedFiles.isNotEmpty()) {
                                                ShareHelper.shareMultipleFiles(context, selectedFiles)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val defaultTitle = when (initialMode) {
                    "VIDEOS" -> "Videos"
                    "AUDIO" -> "Audio"
                    "STARRED" -> "Starred"
                    "ALBUMS" -> "Albums"
                    else -> "Images & Media"
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        if (onBack != null || proState.activeAlbum != null) {
                            M3ETonalIconButton(
                                onClick = {
                                    if (proState.activeAlbum != null) {
                                        gallery.selectAlbum(null)
                                        gallery.setLayoutMode(GalleryLayoutMode.ALBUMS)
                                        activePill = "ALBUMS"
                                    } else {
                                        onBack?.invoke()
                                    }
                                },
                                icon = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                size = 40.dp,
                                iconSize = 19.dp
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                        }
                        Column {
                            Text(
                                text = proState.activeAlbum ?: defaultTitle,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.35).sp,
                                fontFamily = JakartaFontFamily,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val countLabel = if (proState.items.size == 1) "1 item" else "${proState.items.size} items"
                            val sizeLabel = if (totalBytes > 0L) " • ${formatBytes(totalBytes)}" else ""
                            Text(
                                text = "$countLabel$sizeLabel",
                                fontSize = 11.5.sp,
                                color = scheme.onSurfaceVariant,
                                fontFamily = JakartaFontFamily
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                            onClick = { gallery.cycleGridColumns() },
                            icon = Icons.Default.GridView,
                            contentDescription = "Grid Density (${proState.gridColumns} cols)",
                            size = 38.dp,
                            iconSize = 18.dp
                        )
                        M3ETonalIconButton(
                            onClick = { showCreateAlbumDialog = true },
                            icon = Icons.Default.CreateNewFolder,
                            contentDescription = "New Album",
                            size = 38.dp,
                            iconSize = 18.dp
                        )
                        Box {
                            M3ETonalIconButton(
                                onClick = { showSortMenu = true },
                                icon = Icons.Default.MoreVert,
                                contentDescription = "Sort & Filter",
                                size = 38.dp,
                                iconSize = 18.dp
                            )
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                GallerySortOrder.entries.forEach { order ->
                                    val selected = proState.sortOrder == order
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = order.label,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                color = if (selected) scheme.primary else scheme.onSurface,
                                                fontFamily = JakartaFontFamily
                                            )
                                        },
                                        trailingIcon = if (selected) {
                                            { Icon(Icons.Default.Check, contentDescription = null, tint = scheme.primary) }
                                        } else null,
                                        onClick = {
                                            gallery.setSortOrder(order)
                                            showSortMenu = false
                                        }
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Select all (${proState.items.size})", fontFamily = JakartaFontFamily) },
                                    onClick = {
                                        showSortMenu = false
                                        gallery.selectAllItems()
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (showSearchBar) {
                VercelSearchBar(
                    value = proState.searchQuery,
                    onValueChange = { gallery.setSearchQuery(it) },
                    placeholder = "Search media...",
                    imeAction = ImeAction.Search,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                )
            }

            // Material 3 Expressive Connected Filter Group (preserves media kind filter on VIDEOS / AUDIO)
            val currentMediaKind = remember(initialMode) {
                when (initialMode) {
                    "VIDEOS" -> MediaFilterKind.VIDEO
                    "AUDIO" -> MediaFilterKind.AUDIO
                    else -> MediaFilterKind.ALL
                }
            }
            M3EConnectedButtonGroup(
                items = listOf(
                    "PHOTOS" to "All",
                    "ALBUMS" to "Albums",
                    "STARRED" to "Starred",
                    "SAFE" to "Safe",
                    "DEVICE" to "Phone"
                ),
                selected = activePill,
                onSelect = { key ->
                    activePill = key
                    when (key) {
                        "PHOTOS" -> {
                            gallery.setSourceTab(GallerySourceTab.WORKSPACE_ALBUMS)
                            gallery.selectAlbum(null)
                            gallery.setLayoutMode(GalleryLayoutMode.TIMELINE)
                            gallery.setMediaFilter(currentMediaKind)
                        }
                        "ALBUMS" -> {
                            gallery.setSourceTab(GallerySourceTab.WORKSPACE_ALBUMS)
                            gallery.selectAlbum(null)
                            gallery.setLayoutMode(GalleryLayoutMode.ALBUMS)
                            gallery.setMediaFilter(currentMediaKind)
                        }
                        "STARRED" -> {
                            gallery.setSourceTab(GallerySourceTab.WORKSPACE_ALBUMS)
                            gallery.selectAlbum(null)
                            gallery.setLayoutMode(GalleryLayoutMode.FAVORITES)
                            gallery.setMediaFilter(currentMediaKind)
                        }
                        "SAFE" -> {
                            gallery.setSourceTab(GallerySourceTab.ENCRYPTED_LOCKER)
                            gallery.setMediaFilter(currentMediaKind)
                        }
                        "DEVICE" -> {
                            gallery.setSourceTab(GallerySourceTab.DEVICE_MEDIA)
                            gallery.setMediaFilter(currentMediaKind)
                        }
                    }
                },
                modifier = Modifier.padding(bottom = 10.dp)
            )

            NoticeWithUndoBanner(
                message = notice,
                canUndoTrash = proState.lastTrashBatchId != null,
                onUndo = { gallery.undoLastTrash() },
                onDismiss = { gallery.clearNotice() }
            )

            if (proState.selectedIds.isNotEmpty()) {
                Text(
                    text = "Tip: Long-press and drag across tiles to select ranges.",
                    fontSize = 11.5.sp,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }

            // Main Content: Albums Grid OR Findex-Optimized Drag-Select Photo/Video/Audio Grid
            if (proState.isLoading && proState.items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    M3ESkeletonList(count = 6)
                }
            } else if (activePill == "ALBUMS" && proState.activeAlbum == null) {
                if (proState.albums.isEmpty()) {
                    GalleryCategoryEmptyState(
                        initialMode = initialMode,
                        activePill = activePill,
                        searchQuery = proState.searchQuery,
                        onClearSearch = { gallery.setSearchQuery("") },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(156.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = dockClearance + 88.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(proState.albums, key = { it.name }) { album ->
                            CleanAlbumCard(
                                album = album,
                                gallery = gallery,
                                onClick = {
                                    gallery.selectAlbum(album.name)
                                    activePill = "PHOTOS"
                                }
                            )
                        }
                    }
                }
            } else if (proState.items.isEmpty()) {
                GalleryCategoryEmptyState(
                    initialMode = initialMode,
                    activePill = activePill,
                    searchQuery = proState.searchQuery,
                    onClearSearch = { gallery.setSearchQuery("") },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(proState.gridColumns.coerceIn(1, 4)),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = dockClearance + 88.dp),
                    modifier = Modifier
                        .weight(1f)
                        .galleryDragToSelect(
                            items = proState.items,
                            selectedIds = proState.selectedIds,
                            onSelectionChange = { gallery.setSelectedIds(it) },
                            gridState = gridState
                        )
                ) {
                    items(proState.items, key = { it.id }) { item ->
                        val isSelected = item.id in proState.selectedIds
                        CleanPhotoTile(
                            item = item,
                            isSelected = isSelected,
                            showLabel = proState.gridColumns <= 2 || item.kind == FileKind.AUDIO,
                            gallery = gallery,
                            onClick = {
                                when {
                                    proState.selectedIds.isNotEmpty() -> gallery.toggleSelectItem(item.id)
                                    item.kind == FileKind.AUDIO && item.localFile != null -> {
                                        activeAudioPath = item.localFile.absolutePath
                                    }
                                    item.kind == FileKind.AUDIO -> {
                                        ShareHelper.playMediaItem(context, item)
                                    }
                                    else -> {
                                        activeLightboxItem = item
                                    }
                                }
                            },
                            onLongClick = {
                                gallery.toggleSelectItem(item.id)
                            }
                        )
                    }
                }
            }
        }

        // Category-aware FAB lifted cleanly above the floating bottom navigation bar
        val fabLabel = when {
            initialMode == "VIDEOS" || proState.mediaFilter == MediaFilterKind.VIDEO -> "Add Videos"
            initialMode == "AUDIO" || proState.mediaFilter == MediaFilterKind.AUDIO -> "Add Audio"
            else -> "Add Media"
        }
        val fabIcon = when {
            initialMode == "VIDEOS" || proState.mediaFilter == MediaFilterKind.VIDEO -> Icons.Default.Movie
            initialMode == "AUDIO" || proState.mediaFilter == MediaFilterKind.AUDIO -> Icons.Default.MusicNote
            else -> Icons.Default.AddPhotoAlternate
        }

        M3EExtendedFab(
            text = fabLabel,
            icon = fabIcon,
            onClick = { importMediaLauncher.launch(importMimeTypes) },
            containerColor = scheme.primary,
            contentColor = scheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = dockClearance + 16.dp)
                .testTag("fab_gallery_add_media")
        )
    }

    // Findex-Style Full-Screen Media Viewer with HorizontalPager, Filmstrip, Inline VideoView & EXIF Details Sheet
    activeLightboxItem?.let { initialItem ->
        val viewerItems = remember(proState.items, initialItem.id) {
            val mediaOnly = proState.items.filter { it.kind == FileKind.IMAGE || it.kind == FileKind.VIDEO }
            if (mediaOnly.any { it.id == initialItem.id }) mediaOnly else listOf(initialItem)
        }
        FindexMediaViewerDialog(
            items = viewerItems,
            initialItem = initialItem,
            gallery = gallery,
            onDismiss = { activeLightboxItem = null },
            onToggleFavorite = { target ->
                gallery.toggleFavorite(target)
            },
            onMoveToSafeFolder = { target ->
                gallery.lockItemToVault(target)
                if (viewerItems.size <= 1) activeLightboxItem = null
            },
            onShare = { target ->
                ShareHelper.shareGalleryMediaItem(context, target)
            },
            onExport = { target ->
                exportTargetMedia = target
                exportMediaLauncher.launch(target.name)
            },
            onDelete = { target ->
                gallery.deleteMediaItem(target, permanent = false)
                if (viewerItems.size <= 1) activeLightboxItem = null
            }
        )
    }

    // Built-In Audio Player Overlay for Audio items
    activeAudioPath?.let { audioPath ->
        val playlist = remember(proState.items) {
            proState.items
                .filter { it.kind == FileKind.AUDIO && it.localFile != null }
                .mapNotNull { it.localFile?.absolutePath }
        }
        BuiltInAudioPlayerOverlay(
            initialFilePath = audioPath,
            siblingAudioPaths = playlist,
            onClose = { activeAudioPath = null }
        )
    }

    // Batch Image Compressor / Converter Dialog for selected Gallery images
    if (showCompressDialog) {
        val selectedPaths = remember(proState.items, proState.selectedIds) {
            proState.items
                .filter { it.id in proState.selectedIds && it.kind == FileKind.IMAGE && it.localFile != null }
                .mapNotNull { it.localFile?.absolutePath }
        }
        if (selectedPaths.isNotEmpty()) {
            val fmViewModel: com.hollow.mount.isolation.feature.files.FileManagerViewModel =
                viewModel(factory = AppViewModelProvider.Factory)
            ImageCompressDialog(
                imagePaths = selectedPaths,
                onDismiss = { showCompressDialog = false },
                onConfirm = { options ->
                    showCompressDialog = false
                    fmViewModel.compressImages(selectedPaths, options)
                    gallery.clearSelection()
                }
            )
        }
    }

    // Move to Recycle Bin vs Permanent Delete confirmation dialog
    if (showDeleteConfirmDialog) {
        val count = proState.selectedIds.size
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = {
                Text(
                    text = "Delete $count item(s)?",
                    fontWeight = FontWeight.Bold,
                    fontFamily = JakartaFontFamily
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Move selected media to the Recycle Bin (recoverable for 30 days) or delete permanently.",
                        fontFamily = JakartaFontFamily
                    )
                    TextButton(
                        onClick = {
                            showDeleteConfirmDialog = false
                            gallery.batchDeleteSelected(permanent = true)
                            onMediaChanged()
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            text = "Delete Forever instead",
                            color = scheme.error,
                            fontWeight = FontWeight.Bold,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            },
            confirmButton = {
                M3EButton(
                    onClick = {
                        showDeleteConfirmDialog = false
                        gallery.batchDeleteSelected(permanent = false)
                        onMediaChanged()
                    }
                ) {
                    Text("Move to Bin", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirmDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    if (showCreateAlbumDialog) {
        var albumName by remember { mutableStateOf("") }
        var albumError by remember { mutableStateOf<String?>(null) }
        val submitAlbum = {
            val trimmed = albumName.trim()
            val err = when {
                trimmed.isEmpty() -> "Album name cannot be empty."
                trimmed == "." || trimmed == ".." -> "Invalid album name."
                trimmed.contains('/') || trimmed.contains('\\') -> "Album name cannot contain slashes."
                else -> null
            }
            if (err != null) {
                albumError = err
            } else {
                gallery.createNewAlbum(trimmed)
                showCreateAlbumDialog = false
            }
        }
        AlertDialog(
            onDismissRequest = { showCreateAlbumDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = {
                Text("New Album", fontWeight = FontWeight.Bold, fontFamily = JakartaFontFamily)
            },
            text = {
                OutlinedTextField(
                    value = albumName,
                    onValueChange = { albumName = it; albumError = null },
                    label = { Text("Album name", fontFamily = JakartaFontFamily) },
                    isError = albumError != null,
                    supportingText = albumError?.let { msg -> { Text(msg, fontFamily = JakartaFontFamily) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitAlbum() }),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                M3EButton(onClick = submitAlbum) {
                    Text("Create", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showCreateAlbumDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }
}

@Composable
private fun GalleryCategoryEmptyState(
    initialMode: String,
    activePill: String,
    searchQuery: String = "",
    onClearSearch: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val isSearchEmpty = searchQuery.isNotBlank()
    val (icon, title, subtitle) = when {
        isSearchEmpty -> Triple(
            Icons.Default.Search,
            "No matching media",
            "No items match \"${searchQuery.trim()}\"."
        )
        activePill == "ALBUMS" -> Triple(
            Icons.Default.PhotoAlbum,
            "No albums yet",
            "Create a new album above or import media into Hollow Drive."
        )
        activePill == "STARRED" -> Triple(
            Icons.Default.Star,
            "No starred media yet",
            "Tap the heart icon on any photo or video to star it."
        )
        activePill == "SAFE" -> Triple(
            Icons.Default.Lock,
            "No locked media in Safe Folder",
            "Select any photo or video and tap the Lock icon to encrypt it."
        )
        initialMode == "VIDEOS" -> Triple(
            Icons.Default.Movie,
            "No videos here yet",
            "Tap 'Add Videos' below to import video clips into Hollow."
        )
        initialMode == "AUDIO" -> Triple(
            Icons.Default.MusicNote,
            "No audio tracks here yet",
            "Tap 'Add Audio' below to import music or voice notes into Hollow."
        )
        else -> Triple(
            Icons.Default.Image,
            "No photos here yet",
            "Tap 'Add Media' below to import pictures and videos into Hollow."
        )
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerLow)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(30.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = JakartaFontFamily,
                color = scheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = scheme.onSurfaceVariant,
                fontFamily = JakartaFontFamily,
                textAlign = TextAlign.Center
            )
            if (isSearchEmpty) {
                Spacer(modifier = Modifier.height(10.dp))
                TextButton(
                    onClick = onClearSearch,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Clear search", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * Google Photos / Findex-style Drag-to-Select modifier for Gallery LazyVerticalGrid.
 */
@Composable
private fun Modifier.galleryDragToSelect(
    items: List<GalleryMediaItem>,
    selectedIds: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    gridState: LazyGridState
): Modifier {
    val haptics = LocalHapticFeedback.current
    val currentItems by rememberUpdatedState(items)
    val currentSelection by rememberUpdatedState(selectedIds)
    val density = LocalDensity.current
    val edgePx = with(density) { 68.dp.toPx() }
    val maxSpeedPx = with(density) { 18.dp.toPx() }
    val gestureEdgePx = with(density) { 24.dp.toPx() }

    var anchor by remember { mutableIntStateOf(-1) }
    var lastRangeEnd by remember { mutableIntStateOf(-1) }
    var baseSelection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pointer by remember { mutableStateOf<Offset?>(null) }
    var viewportHeight by remember { mutableFloatStateOf(0f) }
    var autoScrollSpeed by remember { mutableFloatStateOf(0f) }

    fun indexAt(offset: Offset): Int {
        val key = gridState.itemKeyAtOffset(offset) as? String ?: return -1
        return currentItems.indexOfFirst { it.id == key }
    }

    fun applyRange() {
        val pos = pointer ?: return
        val idx = indexAt(pos)
        if (anchor < 0 || idx < 0) return
        if (idx != lastRangeEnd) {
            lastRangeEnd = idx
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        val range = minOf(anchor, idx)..maxOf(anchor, idx)
        val added = range.mapNotNull { currentItems.getOrNull(it)?.id }
        onSelectionChange(baseSelection + added)
    }

    LaunchedEffect(autoScrollSpeed) {
        while (autoScrollSpeed != 0f) {
            gridState.scrollBy(autoScrollSpeed)
            applyRange()
            delay(16L)
        }
    }

    return this
        .onSizeChanged { viewportHeight = it.height.toFloat() }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.position.x < gestureEdgePx || down.position.x > size.width - gestureEdgePx) {
                    return@awaitEachGesture
                }
                val startIdx = indexAt(down.position)
                if (startIdx < 0) return@awaitEachGesture

                val longPressTimeout = viewConfiguration.longPressTimeoutMillis
                val touchSlop = viewConfiguration.touchSlop
                val downTime = down.uptimeMillis
                var longPressed = false

                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUp() || !change.pressed) {
                        if (longPressed) {
                            anchor = -1
                            pointer = null
                            autoScrollSpeed = 0f
                            lastRangeEnd = -1
                        }
                        break
                    }
                    if (!longPressed) {
                        val moved = (change.position - down.position).getDistance()
                        if (moved > touchSlop) break
                        if (change.uptimeMillis - downTime >= longPressTimeout) {
                            longPressed = true
                            anchor = startIdx
                            lastRangeEnd = startIdx
                            baseSelection = currentSelection
                            pointer = change.position
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            applyRange()
                            change.consume()
                        }
                    } else {
                        change.consume()
                        pointer = change.position
                        applyRange()
                        val y = change.position.y
                        val h = viewportHeight
                        autoScrollSpeed = when {
                            y < edgePx -> -maxSpeedPx * ((edgePx - y) / edgePx).coerceIn(0f, 1f)
                            h > 0f && y > h - edgePx -> maxSpeedPx * ((y - (h - edgePx)) / edgePx).coerceIn(0f, 1f)
                            else -> 0f
                        }
                    }
                }
                autoScrollSpeed = 0f
            }
        }
}

@Composable
private fun CleanAlbumCard(
    album: GalleryAlbumSummary,
    gallery: GalleryViewModel,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val initialCover = remember(album.coverItem?.id, album.coverItem?.modifiedMillis) {
        album.coverItem?.let { gallery.peekMediaBitmap(it, fullRes = false)?.asImageBitmap() }
    }
    val coverBitmap by produceState<ImageBitmap?>(initialValue = initialCover, album.coverItem?.id) {
        if (value == null) {
            value = album.coverItem?.let { gallery.loadMediaBitmap(it, fullRes = false)?.asImageBitmap() }
        }
    }

    M3EGroupedCard(
        position = M3EGroupPosition.SINGLE,
        outerRadius = 20.dp,
        containerColor = scheme.surface,
        onClick = onClick
    ) {
        Column {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.25f)
                    .background(scheme.surfaceContainerLow)
            ) {
                val bmp = coverBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = album.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.PhotoAlbum,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = album.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
                Text(
                    text = "${album.itemCount} items • ${formatBytes(album.totalBytes)}",
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CleanPhotoTile(
    item: GalleryMediaItem,
    isSelected: Boolean,
    showLabel: Boolean,
    gallery: GalleryViewModel,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val initialThumb = remember(item.id, item.modifiedMillis) {
        gallery.peekMediaBitmap(item, fullRes = false)?.asImageBitmap()
    }
    val thumb by produceState<ImageBitmap?>(initialValue = initialThumb, item.id, item.modifiedMillis) {
        if (value == null && (item.kind == FileKind.IMAGE || item.kind == FileKind.VIDEO)) {
            value = gallery.loadMediaBitmap(item, fullRes = false)?.asImageBitmap()
        }
    }

    val tileScale by animateFloatAsState(
        targetValue = if (isSelected) 0.94f else 1f,
        animationSpec = M3EMotion.spatialFloatFast,
        label = "gallery_tile_scale"
    )

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .graphicsLayer {
                scaleX = tileScale
                scaleY = tileScale
            }
            .clip(RoundedCornerShape(14.dp))
            .background(scheme.surfaceContainerLow)
            .then(
                if (isSelected) Modifier.border(3.dp, scheme.primary, RoundedCornerShape(14.dp))
                else Modifier
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        val bmp = thumb
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (item.kind == FileKind.VIDEO) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play Video",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize()
            ) {
                Icon(
                    imageVector = when (item.kind) {
                        FileKind.VIDEO -> Icons.Default.Movie
                        FileKind.AUDIO -> Icons.Default.MusicNote
                        else -> Icons.Default.Image
                    },
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        if (showLabel || item.kind == FileKind.VIDEO) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.68f))
                        )
                    )
                    .padding(horizontal = 7.dp, vertical = 5.dp)
            ) {
                Text(
                    text = if (showLabel) item.name else formatBytes(item.sizeBytes),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
            }
        }

        if (item.isFavorite) {
            Icon(
                imageVector = Icons.Default.Favorite,
                contentDescription = "Favorite",
                tint = Color(0xFFFF4D6D),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(16.dp)
            )
        }

        if (item.isEncrypted) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = "Locked",
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .size(14.dp)
            )
        }

        if (isSelected) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(scheme.primary)
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Selected",
                    tint = scheme.onPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * Findex-Ported Full-Screen Media Viewer with:
 * - HorizontalPager swipe between all photos & videos
 * - Animated Bottom Thumbnail Filmstrip bar (`MediaFilmstripBar`)
 * - Pass-through single-finger swipe when unzoomed + smooth 1x..6x pinch-to-zoom & pan when zoomed
 * - Inline `VideoView` video playback with play/pause + external player fallback
 * - Quick 90° rotation, Reset Zoom, Photo Filter Studio (Original / Monochrome / Emerald / Warm / Privacy Blur),
 *   and EXIF + SHA-256 Inspector Bottom Sheet.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun FindexMediaViewerDialog(
    items: List<GalleryMediaItem>,
    initialItem: GalleryMediaItem,
    gallery: GalleryViewModel,
    onDismiss: () -> Unit,
    onToggleFavorite: (GalleryMediaItem) -> Unit,
    onMoveToSafeFolder: (GalleryMediaItem) -> Unit,
    onShare: (GalleryMediaItem) -> Unit,
    onExport: (GalleryMediaItem) -> Unit,
    onDelete: (GalleryMediaItem) -> Unit
) {
    val initialIndex = remember(items, initialItem.id) {
        items.indexOfFirst { it.id == initialItem.id }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { items.size }
    )
    val currentIndex = pagerState.currentPage.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    val currentItem = items.getOrNull(currentIndex) ?: initialItem
    val isVideo = currentItem.kind == FileKind.VIDEO

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme

    var showChrome by remember { mutableStateOf(true) }
    var showDetailsSheet by remember { mutableStateOf(false) }
    var showFilterStrip by remember { mutableStateOf(false) }
    var selectedFilter by remember(currentItem.id) { mutableStateOf(PhotoFilterPreset.NONE) }
    var pageRotation by remember(currentItem.id) { mutableFloatStateOf(0f) }
    var resetZoomToken by remember(currentItem.id) { mutableIntStateOf(0) }
    var isCurrentZoomed by remember(currentItem.id) { mutableStateOf(false) }
    var saveCounter by remember { mutableIntStateOf(0) }

    val exifDetails by produceState<MediaExifDetails?>(initialValue = null, currentItem.id, saveCounter) {
        value = gallery.inspectMediaExif(currentItem)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            color = Color(0xFF0A0D0C),
            contentColor = Color.White,
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // HorizontalPager: swipe smoothly through all photos & videos
                HorizontalPager(
                    state = pagerState,
                    key = { page -> items[page].id },
                    beyondViewportPageCount = 1,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    val pageItem = items[page]
                    val pageIsVideo = pageItem.kind == FileKind.VIDEO
                    val isCurrentPage = page == pagerState.currentPage
                    if (pageIsVideo) {
                        FindexMediaVideoSlide(
                            item = pageItem,
                            gallery = gallery,
                            isCurrentPage = isCurrentPage,
                            onToggleChrome = { showChrome = !showChrome },
                            onOpenExternal = { ShareHelper.playMediaItem(context, pageItem) }
                        )
                    } else {
                        FindexMediaImageSlide(
                            item = pageItem,
                            gallery = gallery,
                            rotationDegrees = if (isCurrentPage) pageRotation else 0f,
                            filterPreset = if (isCurrentPage) selectedFilter else PhotoFilterPreset.NONE,
                            resetToken = if (isCurrentPage) resetZoomToken else 0,
                            saveCounter = saveCounter,
                            onZoomChanged = { zoomed -> if (isCurrentPage) isCurrentZoomed = zoomed },
                            onToggleChrome = { showChrome = !showChrome }
                        )
                    }
                }

                // Top Chrome Bar
                AnimatedVisibility(
                    visible = showChrome,
                    enter = fadeIn() + slideInVertically { -it / 2 },
                    exit = fadeOut() + slideOutVertically { -it / 2 },
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.68f),
                        contentColor = Color.White,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            IconButton(onClick = {
                                if (isCurrentZoomed || pageRotation != 0f) {
                                    pageRotation = 0f
                                    resetZoomToken++
                                } else {
                                    onDismiss()
                                }
                            }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = Color.White
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    text = currentItem.name,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontFamily = JakartaFontFamily
                                )
                                val posText = "${currentIndex + 1} / ${items.size}"
                                val dimText = exifDetails?.dimensions?.takeIf { it != "N/A" }?.let { " • $it" }.orEmpty()
                                Text(
                                    text = "$posText$dimText • ${formatBytes(currentItem.sizeBytes)}",
                                    fontSize = 11.5.sp,
                                    color = Color.White.copy(alpha = 0.76f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontFamily = MonoFontFamily
                                )
                            }

                            if (!isVideo && (isCurrentZoomed || pageRotation != 0f || selectedFilter != PhotoFilterPreset.NONE)) {
                                IconButton(
                                    onClick = {
                                        pageRotation = 0f
                                        selectedFilter = PhotoFilterPreset.NONE
                                        resetZoomToken++
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Reset zoom & rotation",
                                        tint = Color.White
                                    )
                                }
                            }

                            if (!isVideo) {
                                IconButton(onClick = { pageRotation = (pageRotation + 90f) % 360f }) {
                                    Icon(
                                        imageVector = Icons.Default.RotateRight,
                                        contentDescription = "Rotate 90°",
                                        tint = Color.White
                                    )
                                }
                            }

                            IconButton(onClick = { onToggleFavorite(currentItem) }) {
                                Icon(
                                    imageVector = if (currentItem.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                    contentDescription = "Star",
                                    tint = if (currentItem.isFavorite) Color(0xFFFF4D6D) else Color.White
                                )
                            }

                            IconButton(onClick = { showDetailsSheet = true }) {
                                Icon(
                                    imageVector = Icons.Default.Info,
                                    contentDescription = "Details & EXIF",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }

                // Bottom Chrome: Filter Studio + Floating Action Pill + Findex Thumbnail Filmstrip
                AnimatedVisibility(
                    visible = showChrome,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                                )
                            )
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(top = 12.dp, bottom = 14.dp)
                    ) {
                        // Optional Filter & Save Studio bar for Photos
                        if (!isVideo && (showFilterStrip || pageRotation != 0f || selectedFilter != PhotoFilterPreset.NONE) && currentItem.localFile != null) {
                            Surface(
                                color = scheme.surfaceContainerHigh.copy(alpha = 0.94f),
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        itemsIndexed(PhotoFilterPreset.entries) { _, preset ->
                                            val active = selectedFilter == preset
                                            Surface(
                                                color = if (active) scheme.primary else scheme.surfaceContainer,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable { selectedFilter = preset }
                                            ) {
                                                Text(
                                                    text = preset.label,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (active) scheme.onPrimary else scheme.onSurface,
                                                    fontFamily = JakartaFontFamily,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (pageRotation != 0f || selectedFilter != PhotoFilterPreset.NONE) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(
                                            horizontalArrangement = Arrangement.End,
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            TextButton(
                                                onClick = {
                                                    gallery.saveEditedImage(
                                                        item = currentItem,
                                                        rotationDegrees = pageRotation,
                                                        flipHorizontal = false,
                                                        filterPreset = selectedFilter,
                                                        overwrite = false
                                                    )
                                                    pageRotation = 0f
                                                    selectedFilter = PhotoFilterPreset.NONE
                                                    showFilterStrip = false
                                                    saveCounter++
                                                }
                                            ) {
                                                Text("Save Copy", fontSize = 12.sp, fontFamily = JakartaFontFamily)
                                            }
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Button(
                                                onClick = {
                                                    gallery.saveEditedImage(
                                                        item = currentItem,
                                                        rotationDegrees = pageRotation,
                                                        flipHorizontal = false,
                                                        filterPreset = selectedFilter,
                                                        overwrite = true
                                                    )
                                                    pageRotation = 0f
                                                    selectedFilter = PhotoFilterPreset.NONE
                                                    showFilterStrip = false
                                                    saveCounter++
                                                },
                                                shape = RoundedCornerShape(50),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                                modifier = Modifier.height(32.dp)
                                            ) {
                                                Text("Overwrite", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = JakartaFontFamily)
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        }

                        // Floating Pill Action Toolbar
                        Surface(
                            color = scheme.surfaceContainer.copy(alpha = 0.94f),
                            shape = RoundedCornerShape(28.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                if (!isVideo && currentItem.localFile != null) {
                                    LightboxBottomButton(
                                        icon = Icons.Default.Tune,
                                        label = "Filters",
                                        onClick = { showFilterStrip = !showFilterStrip }
                                    )
                                }
                                if (!currentItem.isEncrypted && currentItem.localFile != null) {
                                    LightboxBottomButton(
                                        icon = Icons.Default.Lock,
                                        label = "Safe",
                                        onClick = { onMoveToSafeFolder(currentItem) }
                                    )
                                }
                                LightboxBottomButton(
                                    icon = Icons.Default.Share,
                                    label = "Share",
                                    onClick = { onShare(currentItem) }
                                )
                                LightboxBottomButton(
                                    icon = Icons.Default.Download,
                                    label = "Export",
                                    onClick = { onExport(currentItem) }
                                )
                                LightboxBottomButton(
                                    icon = Icons.Default.Info,
                                    label = "Info",
                                    onClick = { showDetailsSheet = true }
                                )
                                LightboxBottomButton(
                                    icon = Icons.Default.Delete,
                                    label = "Bin",
                                    tint = scheme.error,
                                    onClick = { onDelete(currentItem) }
                                )
                            }
                        }

                        // Findex Horizontal Thumbnail Filmstrip Bar
                        if (items.size > 1) {
                            Spacer(modifier = Modifier.height(10.dp))
                            FindexMediaFilmstripBar(
                                items = items,
                                selectedIndex = currentIndex,
                                gallery = gallery,
                                onSelect = { index ->
                                    scope.launch { pagerState.animateScrollToPage(index) }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDetailsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDetailsSheet = false },
            containerColor = scheme.surfaceContainerLow
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text(
                    text = currentItem.name,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = scheme.onSurface,
                    fontFamily = JakartaFontFamily
                )
                val info = exifDetails
                if (info != null) {
                    ExifDetailRow("Album / Source", currentItem.albumName)
                    ExifDetailRow("Path", info.pathOrSource)
                    ExifDetailRow("Size", formatBytes(info.sizeBytes))
                    if (info.dimensions != "N/A") {
                        ExifDetailRow("Dimensions", info.dimensions)
                    }
                    ExifDetailRow("MIME Type", info.mimeType)
                    val dateStr = remember(info.modifiedMillis) {
                        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(info.modifiedMillis))
                    }
                    ExifDetailRow("Modified", dateStr)
                    ExifDetailRow("SHA-256", info.sha256)
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        M3ELoadingIndicator(size = 32.dp)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun ExifDetailRow(label: String, value: String) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = scheme.primary,
            fontFamily = JakartaFontFamily
        )
        Text(
            text = value,
            fontSize = 12.5.sp,
            color = scheme.onSurface,
            fontFamily = MonoFontFamily
        )
    }
}

/**
 * Findex-ported bottom horizontal filmstrip showing thumbnail previews of all images and videos
 * in the current gallery list with expressive size/border transition on the active item.
 */
@Composable
private fun FindexMediaFilmstripBar(
    items: List<GalleryMediaItem>,
    selectedIndex: Int,
    gallery: GalleryViewModel,
    onSelect: (Int) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val listState = rememberLazyListState()

    LaunchedEffect(selectedIndex, items.size) {
        if (selectedIndex in items.indices) {
            val target = (selectedIndex - 2).coerceAtLeast(0)
            listState.animateScrollToItem(target)
        }
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = scheme.surfaceContainer.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        LazyRow(
            state = listState,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                val selected = index == selectedIndex
                val isVid = item.kind == FileKind.VIDEO
                val thumbWidth by animateDpAsState(
                    targetValue = if (selected) 64.dp else 46.dp,
                    animationSpec = M3EMotion.spatialDpFast,
                    label = "stripWidth"
                )
                val thumbHeight by animateDpAsState(
                    targetValue = if (selected) 52.dp else 46.dp,
                    animationSpec = M3EMotion.spatialDpFast,
                    label = "stripHeight"
                )
                val itemAlpha by animateFloatAsState(
                    targetValue = if (selected) 1f else 0.58f,
                    animationSpec = M3EMotion.fastEffects(),
                    label = "stripAlpha"
                )
                val shape = RoundedCornerShape(if (selected) 12.dp else 8.dp)

                val initialThumb = remember(item.id, item.modifiedMillis) {
                    gallery.peekMediaBitmap(item, fullRes = false)?.asImageBitmap()
                }
                val thumb by produceState<ImageBitmap?>(initialValue = initialThumb, item.id, item.modifiedMillis) {
                    if (value == null) {
                        value = gallery.loadMediaBitmap(item, fullRes = false)?.asImageBitmap()
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(width = thumbWidth, height = thumbHeight)
                        .clip(shape)
                        .background(scheme.surfaceContainerHigh)
                        .then(
                            if (selected) Modifier.border(2.5.dp, scheme.primary, shape)
                            else Modifier
                        )
                        .alpha(itemAlpha)
                        .clickable { onSelect(index) }
                ) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb!!,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (isVid) Icons.Default.Movie else Icons.Default.Image,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (isVid) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(3.dp)
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.72f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Findex-ported interactive zoomable, rotatable image page.
 * Single-finger horizontal drags pass through to HorizontalPager when unzoomed (`scale <= 1.01f`),
 * preventing gesture conflicts while preserving smooth pinch-to-zoom (1x..6x) and pan.
 */
@Composable
private fun FindexMediaImageSlide(
    item: GalleryMediaItem,
    gallery: GalleryViewModel,
    rotationDegrees: Float,
    filterPreset: PhotoFilterPreset,
    resetToken: Int,
    saveCounter: Int,
    onZoomChanged: (Boolean) -> Unit,
    onToggleChrome: () -> Unit
) {
    val initialThumb = remember(item.id, item.modifiedMillis) {
        gallery.peekMediaBitmap(item, fullRes = false)?.asImageBitmap()
    }
    val thumbBitmap by produceState<ImageBitmap?>(initialValue = initialThumb, item.id, item.modifiedMillis) {
        if (value == null) {
            value = gallery.loadMediaBitmap(item, fullRes = false)?.asImageBitmap()
        }
    }
    val fullBitmap by produceState<ImageBitmap?>(initialValue = null, item.id, item.modifiedMillis, filterPreset, saveCounter) {
        val raw = gallery.loadMediaBitmap(item, fullRes = true)
        value = if (raw != null && filterPreset != PhotoFilterPreset.NONE) {
            gallery.applyTransformAndFilter(raw, 0f, false, filterPreset).asImageBitmap()
        } else {
            raw?.asImageBitmap()
        }
    }

    var scale by remember(item.id, resetToken) { mutableFloatStateOf(1f) }
    var offset by remember(item.id, resetToken) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(scale) {
        onZoomChanged(scale > 1.02f)
    }

    val animatedRotation by animateFloatAsState(
        targetValue = rotationDegrees,
        animationSpec = M3EMotion.spatialFloatFast,
        label = "imageRotation"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(item.id, resetToken) {
                detectTapGestures(
                    onTap = { onToggleChrome() },
                    onDoubleTap = {
                        if (scale > 1.15f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    }
                )
            }
            .pointerInput(item.id, resetToken) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val pointerCount = event.changes.count { it.pressed }
                        if (pointerCount > 1 || scale > 1.01f) {
                            val newScale = (scale * zoomChange).coerceIn(1f, 6f)
                            val maxX = ((containerSize.width * (newScale - 1f)) / 2f).coerceAtLeast(0f)
                            val maxY = ((containerSize.height * (newScale - 1f)) / 2f).coerceAtLeast(0f)
                            val candidateX = offset.x + panChange.x
                            val candidateY = offset.y + panChange.y
                            val atHorizontalEdge = pointerCount == 1 &&
                                newScale > 1.01f &&
                                (candidateX > maxX + 8f || candidateX < -maxX - 8f)
                            scale = newScale
                            offset = if (newScale > 1.01f) {
                                Offset(
                                    x = candidateX.coerceIn(-maxX, maxX),
                                    y = candidateY.coerceIn(-maxY, maxY)
                                )
                            } else {
                                Offset.Zero
                            }
                            if (!atHorizontalEdge) {
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        val layerModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
                rotationZ = animatedRotation
            }

        val displayBmp = fullBitmap ?: thumbBitmap
        if (displayBmp != null) {
            Image(
                bitmap = displayBmp,
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = layerModifier
            )
        } else {
            M3ELoadingIndicator(
                color = Color.White,
                containerColor = Color.White.copy(alpha = 0.14f)
            )
        }
    }
}

/**
 * Findex-ported inline Video Slide inside the Media Viewer:
 * Shows the cached video frame thumbnail with a prominent inline Play button (using Android VideoView)
 * plus a one-tap option to open in an external video player.
 */
@Composable
private fun FindexMediaVideoSlide(
    item: GalleryMediaItem,
    gallery: GalleryViewModel,
    isCurrentPage: Boolean,
    onToggleChrome: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var playingInline by remember(item.id) { mutableStateOf(false) }
    var isPaused by remember(item.id) { mutableStateOf(false) }
    var videoViewRef by remember(item.id) { mutableStateOf<VideoView?>(null) }

    val initialThumb = remember(item.id, item.modifiedMillis) {
        gallery.peekMediaBitmap(item, fullRes = false)?.asImageBitmap()
    }
    val thumb by produceState<ImageBitmap?>(initialValue = initialThumb, item.id, item.modifiedMillis) {
        if (value == null) {
            value = gallery.loadMediaBitmap(item, fullRes = false)?.asImageBitmap()
        }
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && playingInline) {
            runCatching { videoViewRef?.stopPlayback() }
            playingInline = false
            isPaused = false
        }
    }

    DisposableEffect(item.id) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggleChrome
            )
    ) {
        val playablePath = item.localFile?.absolutePath
        val playableUri = item.contentUri
        if (playingInline && (playablePath != null || playableUri != null)) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        videoViewRef = this
                        if (playablePath != null) {
                            setVideoPath(playablePath)
                        } else if (playableUri != null) {
                            setVideoURI(playableUri)
                        }
                        setOnPreparedListener { mp ->
                            mp.isLooping = false
                            start()
                            isPaused = false
                        }
                        setOnCompletionListener {
                            playingInline = false
                            isPaused = false
                        }
                        setOnErrorListener { _, _, _ ->
                            playingInline = false
                            onOpenExternal()
                            true
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            FilledTonalIconButton(
                onClick = {
                    val vv = videoViewRef ?: return@FilledTonalIconButton
                    if (vv.isPlaying) {
                        vv.pause()
                        isPaused = true
                    } else {
                        vv.start()
                        isPaused = false
                    }
                },
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(60.dp)
                    .alpha(if (isPaused) 0.95f else 0f)
            ) {
                if (isPaused) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play",
                        modifier = Modifier.size(32.dp)
                    )
                } else {
                    Canvas(modifier = Modifier.size(24.dp)) {
                        val barW = size.width * 0.25f
                        val barH = size.height * 0.72f
                        val topY = (size.height - barH) / 2f
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(size.width * 0.16f, topY),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(size.width * 0.59f, topY),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                    }
                }
            }
        } else {
            if (thumb != null) {
                Image(
                    bitmap = thumb!!,
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FilledIconButton(
                    onClick = {
                        if (playablePath != null || playableUri != null) {
                            playingInline = true
                        } else {
                            onOpenExternal()
                        }
                    },
                    modifier = Modifier.size(72.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = scheme.primaryContainer,
                        contentColor = scheme.onPrimaryContainer
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play Video Inline",
                        modifier = Modifier.size(40.dp)
                    )
                }
                FilledTonalButton(onClick = onOpenExternal) {
                    Icon(
                        imageVector = Icons.Default.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open in Player", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun LightboxBottomButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.height(3.dp))
        Text(text = label, color = tint, fontSize = 10.5.sp, fontFamily = JakartaFontFamily)
    }
}
