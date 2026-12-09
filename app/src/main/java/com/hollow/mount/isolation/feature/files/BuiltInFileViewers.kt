package com.hollow.mount.isolation.feature.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hollow.mount.isolation.util.ShareHelper
import com.hollow.mount.isolation.util.formatBytes
import com.hollow.mount.ui.m3e.M3ELoadingIndicator
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.m3e.m3eGroupPosition
import com.hollow.mount.ui.m3e.rememberM3EGroupedShape
import com.hollow.mount.ui.theme.JakartaFontFamily
import com.hollow.mount.ui.theme.JetBrainsMonoFontFamily as MonoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ============================================================================================
// 1. Built-In PDF Viewer (PdfRenderer, Pinch-to-Zoom, Page Counter)
// ============================================================================================

@Composable
fun BuiltInPdfViewerOverlay(
    filePath: String,
    onClose: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val file = remember(filePath) { File(filePath) }
    var pageCount by remember(filePath) { mutableIntStateOf(0) }
    var errorMsg by remember(filePath) { mutableStateOf<String?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    val listState = rememberLazyListState()

    val currentPage by remember {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceAtLeast(1) }
    }

    var isOpeningPdf by remember(filePath) { mutableStateOf(true) }
    var pdfHandle by remember(filePath) { mutableStateOf<Pair<ParcelFileDescriptor, PdfRenderer>?>(null) }

    LaunchedEffect(filePath) {
        isOpeningPdf = true
        errorMsg = null
        pageCount = 0
        pdfHandle = null
        try {
            val opened = withContext(Dispatchers.IO) {
                com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(file)
                var pfd: ParcelFileDescriptor? = null
                try {
                    pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                    val renderer = PdfRenderer(pfd)
                    pfd to renderer
                } catch (t: Throwable) {
                    try { pfd?.close() } catch (_: Throwable) {}
                    throw t
                }
            }
            pdfHandle = opened
            pageCount = opened.second.pageCount
        } catch (t: Throwable) {
            errorMsg = t.message ?: "Unable to open PDF document."
        } finally {
            isOpeningPdf = false
        }
    }

    DisposableEffect(pdfHandle) {
        val current = pdfHandle
        onDispose {
            try { current?.second?.close() } catch (_: Throwable) {}
            try { current?.first?.close() } catch (_: Throwable) {}
        }
    }

    BackHandler(onBack = onClose)

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextScale = (scale * zoomChange).coerceIn(1f, 3.5f)
        scale = nextScale
        panOffset = if (nextScale <= 1.02f) Offset.Zero else panOffset + panChange
    }

    Surface(
        color = scheme.background,
        modifier = Modifier
            .fillMaxSize()
            .testTag("overlay_pdf_viewer")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                M3ETonalIconButton(
                    onClick = onClose,
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Close PDF",
                    size = 40.dp,
                    iconSize = 19.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.name,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                    if (pageCount > 0) {
                        Text(
                            text = "Page $currentPage of $pageCount • ${formatBytes(file.length())}",
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariant,
                            fontFamily = MonoFontFamily
                        )
                    }
                }
                IconButton(onClick = { ShareHelper.shareFile(context, file) }) {
                    Icon(Icons.Default.Share, contentDescription = "Share PDF", tint = scheme.onSurface)
                }
                IconButton(onClick = { ShareHelper.openFileWithSystem(context, file) }) {
                    Icon(Icons.Default.OpenInNew, contentDescription = "Open externally", tint = scheme.onSurface)
                }
            }

            if (errorMsg != null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = errorMsg ?: "Cannot read PDF",
                        color = scheme.error,
                        fontFamily = JakartaFontFamily,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            } else if (isOpeningPdf) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    M3ELoadingIndicator(size = 44.dp)
                }
            } else if (pdfHandle != null && pageCount > 0) {
                val renderer = pdfHandle!!.second
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    scale = if (scale > 1.2f) 1f else 2.2f
                                    if (scale == 1f) panOffset = Offset.Zero
                                }
                            )
                        }
                        .transformable(state = transformState, enabled = scale > 1.02f)
                ) {
                    LazyColumn(
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = panOffset.x
                                translationY = panOffset.y
                            }
                    ) {
                        items(pageCount, key = { it }) { pageIdx ->
                            PdfPageCard(renderer = renderer, pageIndex = pageIdx)
                        }
                    }

                    // Floating page indicator pill
                    Surface(
                        color = scheme.inverseSurface.copy(alpha = 0.85f),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 16.dp)
                    ) {
                        Text(
                            text = "$currentPage / $pageCount",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.inverseOnSurface,
                            fontFamily = MonoFontFamily,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageCard(renderer: PdfRenderer, pageIndex: Int) {
    val pageBmp by produceState<ImageBitmap?>(initialValue = null, renderer, pageIndex) {
        value = withContext(Dispatchers.IO) {
            synchronized(renderer) {
                try {
                    if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withContext null
                    renderer.openPage(pageIndex).use { page ->
                        val targetW = 900
                        val targetH = ((page.height.toFloat() / page.width.toFloat().coerceAtLeast(1f)) * targetW).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bmp)
                        canvas.drawColor(AndroidColor.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp.asImageBitmap()
                    }
                } catch (_: Throwable) {
                    null
                }
            }
        }
    }

    Surface(
        color = Color.White,
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        val bmp = pageBmp
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "Page ${pageIndex + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
            ) {
                M3ELoadingIndicator(size = 32.dp)
            }
        }
    }
}

// ============================================================================================
// 2. Built-In Audio Player (MediaPlayer, Album Art, Seekbar, Prev/Next in Folder)
// ============================================================================================

@Composable
fun BuiltInAudioPlayerOverlay(
    initialFilePath: String,
    siblingAudioPaths: List<String>,
    onClose: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val playlist = remember(initialFilePath, siblingAudioPaths) {
        if (siblingAudioPaths.contains(initialFilePath)) siblingAudioPaths else listOf(initialFilePath)
    }
    var currentIndex by remember(initialFilePath) {
        mutableIntStateOf(playlist.indexOf(initialFilePath).coerceAtLeast(0))
    }
    val currentFile = remember(currentIndex, playlist) { File(playlist[currentIndex]) }

    var isPlaying by remember { mutableStateOf(false) }
    var isPrepared by remember(currentIndex) { mutableStateOf(false) }
    var isLooping by remember { mutableStateOf(false) }
    var durationMs by remember(currentIndex) { mutableIntStateOf(0) }
    var positionMs by remember(currentIndex) { mutableIntStateOf(0) }
    var titleText by remember(currentIndex) { mutableStateOf(currentFile.nameWithoutExtension) }
    var artistText by remember(currentIndex) { mutableStateOf("Hollow Drive Audio") }
    var albumArt by remember(currentIndex) { mutableStateOf<ImageBitmap?>(null) }

    val mediaPlayer = remember { MediaPlayer() }
    val isDisposed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    LaunchedEffect(currentFile.absolutePath) {
        isPrepared = false
        isPlaying = false
        withContext(Dispatchers.IO) {
            com.hollow.mount.isolation.mount.RootStorageShield.ensureFileReadableBlocking(currentFile)
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(currentFile.absolutePath)
                titleText = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() } ?: currentFile.nameWithoutExtension
                artistText = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() } ?: formatBytes(currentFile.length())
                val artBytes = retriever.embeddedPicture
                albumArt = artBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
            } catch (_: Throwable) {
                titleText = currentFile.nameWithoutExtension
                artistText = formatBytes(currentFile.length())
                albumArt = null
            } finally {
                try { retriever.release() } catch (_: Throwable) {}
            }
        }
        try {
            mediaPlayer.reset()
            mediaPlayer.setDataSource(currentFile.absolutePath)
            mediaPlayer.isLooping = isLooping
            mediaPlayer.setOnPreparedListener { mp ->
                if (isDisposed.get()) return@setOnPreparedListener
                isPrepared = true
                durationMs = mp.duration.coerceAtLeast(1)
                positionMs = 0
                try {
                    mp.start()
                    isPlaying = true
                } catch (_: Throwable) {
                    isPlaying = false
                }
            }
            mediaPlayer.setOnErrorListener { _, _, _ ->
                isPrepared = false
                isPlaying = false
                true
            }
            mediaPlayer.setOnCompletionListener { mp ->
                if (isDisposed.get()) return@setOnCompletionListener
                if (!mp.isLooping) {
                    if (currentIndex < playlist.lastIndex) {
                        currentIndex++
                    } else {
                        isPlaying = false
                        positionMs = durationMs
                    }
                }
            }
            mediaPlayer.prepareAsync()
        } catch (_: Throwable) {
            isPrepared = false
            isPlaying = false
        }
    }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            positionMs = try { mediaPlayer.currentPosition } catch (_: Throwable) { positionMs }
            delay(250L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed.set(true)
            try {
                mediaPlayer.setOnPreparedListener(null)
                mediaPlayer.setOnCompletionListener(null)
                mediaPlayer.setOnErrorListener(null)
                if (mediaPlayer.isPlaying) mediaPlayer.stop()
                mediaPlayer.release()
            } catch (_: Throwable) {
            }
        }
    }

    BackHandler(onBack = onClose)

    Surface(
        color = scheme.background,
        modifier = Modifier
            .fillMaxSize()
            .testTag("overlay_audio_player")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                M3ETonalIconButton(
                    onClick = onClose,
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Close Audio Player",
                    size = 40.dp,
                    iconSize = 19.dp
                )
                Text(
                    text = "Now Playing",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily
                )
                IconButton(onClick = { ShareHelper.shareFile(context, currentFile) }) {
                    Icon(Icons.Default.Share, contentDescription = "Share audio", tint = scheme.onSurface)
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Album Art Card
            Surface(
                color = scheme.primaryContainer,
                shape = RoundedCornerShape(32.dp),
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .aspectRatio(1f)
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    val art = albumArt
                    if (art != null) {
                        Image(
                            bitmap = art,
                            contentDescription = titleText,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.AudioFile,
                            contentDescription = null,
                            tint = scheme.onPrimaryContainer,
                            modifier = Modifier.size(84.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            Text(
                text = titleText,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontFamily = JakartaFontFamily
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = artistText,
                fontSize = 14.sp,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontFamily = JakartaFontFamily
            )

            Spacer(modifier = Modifier.height(22.dp))

            Slider(
                value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat().coerceAtLeast(1f)),
                onValueChange = { pos ->
                    if (!isPrepared) return@Slider
                    positionMs = pos.toInt()
                    try { mediaPlayer.seekTo(pos.toInt()) } catch (_: Throwable) {}
                },
                valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(formatDurationMs(positionMs), fontSize = 12.sp, color = scheme.onSurfaceVariant, fontFamily = MonoFontFamily)
                Text(formatDurationMs(durationMs), fontSize = 12.sp, color = scheme.onSurfaceVariant, fontFamily = MonoFontFamily)
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Transport Controls
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                M3ETonalIconButton(
                    onClick = {
                        isLooping = !isLooping
                        try { mediaPlayer.isLooping = isLooping } catch (_: Throwable) {}
                    },
                    icon = Icons.Default.Refresh,
                    contentDescription = "Loop",
                    size = 44.dp,
                    iconSize = 20.dp,
                    containerColor = if (isLooping) scheme.primaryContainer else scheme.surfaceContainerHigh,
                    contentColor = if (isLooping) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                )

                OutlinedButton(
                    onClick = {
                        if (currentIndex > 0) currentIndex-- else if (isPrepared) try { mediaPlayer.seekTo(0); positionMs = 0 } catch (_: Throwable) {}
                    },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text("Prev", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }

                Surface(
                    color = scheme.primary,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .clickable {
                            if (!isPrepared) return@clickable
                            try {
                                if (mediaPlayer.isPlaying) {
                                    mediaPlayer.pause()
                                    isPlaying = false
                                } else {
                                    mediaPlayer.start()
                                    isPlaying = true
                                }
                            } catch (_: Throwable) {}
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isPlaying) {
                            Canvas(modifier = Modifier.size(22.dp)) {
                                val barW = size.width * 0.24f
                                drawLine(
                                    color = scheme.onPrimary,
                                    start = Offset(size.width * 0.3f, size.height * 0.16f),
                                    end = Offset(size.width * 0.3f, size.height * 0.84f),
                                    strokeWidth = barW,
                                    cap = StrokeCap.Round
                                )
                                drawLine(
                                    color = scheme.onPrimary,
                                    start = Offset(size.width * 0.7f, size.height * 0.16f),
                                    end = Offset(size.width * 0.7f, size.height * 0.84f),
                                    strokeWidth = barW,
                                    cap = StrokeCap.Round
                                )
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Play",
                                tint = scheme.onPrimary,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = { if (currentIndex < playlist.lastIndex) currentIndex++ },
                    enabled = currentIndex < playlist.lastIndex,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text("Next", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

private fun formatDurationMs(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format("%d:%02d", mins, secs)
}

// ============================================================================================
// 3. Upgraded Code / Text Viewer & Editor (Line Numbers, In-File Search, Large-File Safe)
// ============================================================================================

@Composable
fun UpgradedTextViewerOverlay(
    entry: FileEntryItem,
    fmViewModel: FileManagerViewModel,
    onClose: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var content by remember(entry.path) { mutableStateOf("") }
    var isLoaded by remember(entry.path) { mutableStateOf(false) }
    var isEditing by remember(entry.path) { mutableStateOf(false) }
    var showLineNumbers by remember { mutableStateOf(true) }
    var showSearch by remember { mutableStateOf(false) }
    var searchTerm by remember { mutableStateOf("") }

    LaunchedEffect(entry.path) {
        content = fmViewModel.readTextFileContent(entry.path)
        isLoaded = true
    }

    BackHandler(onBack = onClose)

    val lines = remember(content) { content.split('\n') }
    val matchCount = remember(content, searchTerm) {
        if (searchTerm.isBlank()) 0
        else Regex(Regex.escape(searchTerm), RegexOption.IGNORE_CASE).findAll(content).count()
    }

    Surface(
        color = scheme.background,
        modifier = Modifier
            .fillMaxSize()
            .testTag("overlay_text_viewer")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                M3ETonalIconButton(
                    onClick = onClose,
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    size = 40.dp,
                    iconSize = 19.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.name,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = "${lines.size} lines • ${formatBytes(entry.sizeBytes)}",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = MonoFontFamily
                    )
                }
                IconButton(onClick = { showSearch = !showSearch }) {
                    Icon(Icons.Default.Search, contentDescription = "Find in file", tint = scheme.onSurface)
                }
                TextButton(onClick = { showLineNumbers = !showLineNumbers }) {
                    Text(if (showLineNumbers) "#" else "Aa", fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold)
                }
                if (isEditing) {
                    Button(
                        onClick = {
                            fmViewModel.saveTextFileContent(entry.path, content)
                            isEditing = false
                        },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("Save", fontSize = 12.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    TextButton(onClick = { isEditing = true }) {
                        Text("Edit", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (showSearch) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    OutlinedTextField(
                        value = searchTerm,
                        onValueChange = { searchTerm = it },
                        placeholder = { Text("Find in file...", fontSize = 13.sp, fontFamily = JakartaFontFamily) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        trailingIcon = {
                            if (searchTerm.isNotBlank()) {
                                Text(
                                    text = "$matchCount",
                                    fontSize = 12.sp,
                                    color = scheme.primary,
                                    fontFamily = MonoFontFamily,
                                    modifier = Modifier.padding(end = 10.dp)
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (!isLoaded) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    M3ELoadingIndicator()
                }
            } else if (isEditing) {
                BasicTextField(
                    value = content,
                    onValueChange = { content = it },
                    textStyle = TextStyle(
                        fontFamily = MonoFontFamily,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = scheme.onSurface
                    ),
                    cursorBrush = SolidColor(scheme.primary),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .verticalScroll(rememberScrollState())
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    itemsIndexed(lines) { idx, line ->
                        val isMatch = searchTerm.isNotBlank() && line.contains(searchTerm, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .background(if (isMatch) scheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
                                .padding(vertical = 1.dp)
                        ) {
                            if (showLineNumbers) {
                                Text(
                                    text = String.format("%4d  ", idx + 1),
                                    fontSize = 12.sp,
                                    color = scheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    fontFamily = MonoFontFamily
                                )
                            }
                            Text(
                                text = line,
                                fontSize = 12.5.sp,
                                color = scheme.onSurface,
                                fontFamily = MonoFontFamily
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================================
// 4. In-Archive Browser Overlay (Browse ZIP/JAR/APK without extracting whole archive)
// ============================================================================================

@Composable
fun ArchiveBrowserOverlay(
    archiveEntry: FileEntryItem,
    onExtractAll: () -> Unit,
    onPreviewExtractedFile: (File) -> Unit,
    onClose: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var allEntries by remember(archiveEntry.path) { mutableStateOf<List<ArchiveEntryItem>>(emptyList()) }
    var currentInnerDir by remember(archiveEntry.path) { mutableStateOf("") }
    var isLoading by remember(archiveEntry.path) { mutableStateOf(true) }
    var extractingEntry by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember(archiveEntry.path) { mutableStateOf<String?>(null) }

    LaunchedEffect(archiveEntry.path) {
        isLoading = true
        errorMsg = null
        try {
            allEntries = HollowArchiveBrowser.listAllEntries(archiveEntry.path)
        } catch (t: Throwable) {
            errorMsg = t.message ?: "Unable to read archive."
        }
        isLoading = false
    }

    val visibleEntries = remember(allEntries, currentInnerDir) {
        HollowArchiveBrowser.childrenAt(allEntries, currentInnerDir)
    }

    BackHandler {
        if (currentInnerDir.isNotEmpty()) {
            currentInnerDir = currentInnerDir.substringBeforeLast('/', "")
        } else {
            onClose()
        }
    }

    Surface(
        color = scheme.background,
        modifier = Modifier
            .fillMaxSize()
            .testTag("overlay_archive_browser")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
            ) {
                M3ETonalIconButton(
                    onClick = {
                        if (currentInnerDir.isNotEmpty()) {
                            currentInnerDir = currentInnerDir.substringBeforeLast('/', "")
                        } else {
                            onClose()
                        }
                    },
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    size = 40.dp,
                    iconSize = 19.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = archiveEntry.name,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                    Text(
                        text = if (currentInnerDir.isEmpty()) "${allEntries.size} entries inside archive" else "/$currentInnerDir",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = MonoFontFamily
                    )
                }
                Button(
                    onClick = {
                        onExtractAll()
                        onClose()
                    },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Icon(Icons.Default.Unarchive, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Extract All", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = JakartaFontFamily)
                }
            }

            if (extractingEntry != null) {
                Surface(
                    color = scheme.secondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Text(
                        text = "Opening $extractingEntry...",
                        fontSize = 12.5.sp,
                        color = scheme.onSecondaryContainer,
                        fontFamily = JakartaFontFamily,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            when {
                isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        M3ELoadingIndicator()
                    }
                }
                errorMsg != null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(errorMsg ?: "Error", color = scheme.error, fontFamily = JakartaFontFamily)
                    }
                }
                visibleEntries.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Archive folder is empty", color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
                    }
                }
                else -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        itemsIndexed(visibleEntries, key = { _, e -> e.fullPath }) { idx, item ->
                            val shape = rememberM3EGroupedShape(m3eGroupPosition(idx, visibleEntries.size), pressed = false)
                            Surface(
                                color = scheme.surfaceContainerLow,
                                shape = shape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .clickable {
                                        if (item.isDirectory) {
                                            currentInnerDir = item.fullPath
                                        } else {
                                            scope.launch {
                                                extractingEntry = item.name
                                                try {
                                                    val cached = HollowArchiveBrowser.extractEntryToPreviewCache(
                                                        context = context,
                                                        archivePath = archiveEntry.path,
                                                        entryFullPath = item.fullPath
                                                    )
                                                    extractingEntry = null
                                                    onPreviewExtractedFile(cached)
                                                } catch (t: Throwable) {
                                                    extractingEntry = null
                                                    errorMsg = t.message ?: "Failed to preview ${item.name}"
                                                }
                                            }
                                        }
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(scheme.primaryContainer.copy(alpha = 0.7f))
                                    ) {
                                        Icon(
                                            imageVector = if (item.isDirectory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
                                            contentDescription = null,
                                            tint = scheme.onPrimaryContainer,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.name,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontFamily = JakartaFontFamily
                                        )
                                        if (!item.isDirectory) {
                                            Text(
                                                text = "${formatBytes(item.sizeBytes)} • compressed ${formatBytes(item.compressedBytes)}",
                                                fontSize = 11.5.sp,
                                                color = scheme.onSurfaceVariant,
                                                fontFamily = MonoFontFamily
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================================
// 5. Batch Image Compressor / Converter Dialog
// ============================================================================================

@Composable
fun ImageCompressDialog(
    imagePaths: List<String>,
    onConfirm: (ImageCompressConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var format by remember { mutableStateOf(ImageOutputFormat.WEBP) }
    var quality by remember { mutableFloatStateOf(80f) }
    var maxDimPx by remember { mutableStateOf<Int?>(null) }
    var replaceOriginals by remember { mutableStateOf(false) }

    val resOptions = listOf(
        null to "Original",
        2048 to "2048px",
        1440 to "1440px",
        1080 to "1080px"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(26.dp),
        containerColor = scheme.surfaceContainerHigh,
        title = {
            Text(
                text = "Compress ${imagePaths.size} image(s)",
                fontWeight = FontWeight.Bold,
                fontFamily = JakartaFontFamily
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Output format", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ImageOutputFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = format == fmt,
                            onClick = { format = fmt },
                            label = { Text(fmt.label, fontFamily = JakartaFontFamily, fontSize = 12.5.sp) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        )
                    }
                }

                if (format != ImageOutputFormat.PNG) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Quality", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
                        Text("${quality.toInt()}%", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = scheme.primary, fontFamily = MonoFontFamily)
                    }
                    Slider(
                        value = quality,
                        onValueChange = { quality = it },
                        valueRange = 30f..100f
                    )
                }

                Text("Max resolution", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    resOptions.forEach { (px, label) ->
                        FilterChip(
                            selected = maxDimPx == px,
                            onClick = { maxDimPx = px },
                            label = { Text(label, fontFamily = JakartaFontFamily, fontSize = 12.sp) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Replace originals", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = JakartaFontFamily)
                        Text("Off saves compressed copies alongside originals", fontSize = 11.5.sp, color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
                    }
                    Switch(checked = replaceOriginals, onCheckedChange = { replaceOriginals = it })
                }
            }
        },
        confirmButton = {
            com.hollow.mount.ui.m3e.M3EButton(
                onClick = {
                    onConfirm(
                        ImageCompressConfig(
                            format = format,
                            quality = quality.toInt(),
                            maxDimensionPx = maxDimPx,
                            replaceOriginal = replaceOriginals
                        )
                    )
                }
            ) {
                Text("Compress", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Cancel", fontFamily = JakartaFontFamily)
            }
        }
    )
}

// ============================================================================================
// 6. Recycle Bin Overlay (30-Day Retention, Restore, Delete Forever, Empty Bin)
// ============================================================================================

@Composable
fun RecycleBinOverlay(
    fmViewModel: FileManagerViewModel,
    onClose: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val trashItems by fmViewModel.trashItems.collectAsState()
    val activeOp by fmViewModel.activeOperation.collectAsState()
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showEmptyConfirm by remember { mutableStateOf(false) }
    var showDeleteSelectedConfirm by remember { mutableStateOf(false) }

    val totalTrashBytes = remember(trashItems) { trashItems.sumOf { it.sizeBytes } }

    BackHandler {
        if (selectedIds.isNotEmpty()) selectedIds = emptySet() else onClose()
    }

    Surface(
        color = scheme.background,
        modifier = Modifier
            .fillMaxSize()
            .testTag("overlay_recycle_bin")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp)
                ) {
                    M3ETonalIconButton(
                        onClick = onClose,
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        size = 40.dp,
                        iconSize = 19.dp
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Recycle Bin",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = scheme.onSurface,
                            fontFamily = JakartaFontFamily
                        )
                        Text(
                            text = "${trashItems.size} item(s) • ${formatBytes(totalTrashBytes)} • Auto-deletes after 30 days",
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = JakartaFontFamily
                        )
                    }
                    if (trashItems.isNotEmpty()) {
                        TextButton(
                            onClick = { showEmptyConfirm = true },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Empty", color = scheme.error, fontWeight = FontWeight.SemiBold, fontFamily = JakartaFontFamily)
                        }
                    }
                }

                OperationProgressBanner(
                    operation = activeOp,
                    onCancel = { fmViewModel.cancelActiveOperation() }
                )

                if (selectedIds.isNotEmpty()) {
                    Surface(
                        color = scheme.primaryContainer,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "${selectedIds.size} selected",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = scheme.onPrimaryContainer,
                                fontFamily = JakartaFontFamily
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                com.hollow.mount.ui.m3e.M3EButton(
                                    onClick = {
                                        fmViewModel.restoreTrashItems(selectedIds.toList())
                                        selectedIds = emptySet()
                                    },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                ) {
                                    Text("Restore", fontSize = 12.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                                }
                                TextButton(
                                    onClick = { showDeleteSelectedConfirm = true },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("Delete", color = scheme.error, fontSize = 12.5.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                if (trashItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(scheme.surfaceContainerHigh)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = scheme.primary,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("Recycle Bin is empty", fontSize = 17.sp, fontWeight = FontWeight.Bold, fontFamily = JakartaFontFamily)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Deleted files stay here privately for 30 days before permanent removal.",
                                fontSize = 13.sp,
                                color = scheme.onSurfaceVariant,
                                fontFamily = JakartaFontFamily
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = PaddingValues(bottom = 28.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        itemsIndexed(trashItems, key = { _, item -> item.id }) { idx, item ->
                            val checked = item.id in selectedIds
                            val shape = rememberM3EGroupedShape(m3eGroupPosition(idx, trashItems.size), pressed = false)
                            Surface(
                                color = if (checked) scheme.primaryContainer.copy(alpha = 0.5f) else scheme.surfaceContainerLow,
                                shape = shape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .clickable {
                                        selectedIds = if (checked) selectedIds - item.id else selectedIds + item.id
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = {
                                            selectedIds = if (checked) selectedIds - item.id else selectedIds + item.id
                                        }
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.name,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontFamily = JakartaFontFamily
                                        )
                                        Text(
                                            text = "${formatBytes(item.sizeBytes)} • ${item.daysRemaining()}d left",
                                            fontSize = 11.5.sp,
                                            color = scheme.onSurfaceVariant,
                                            fontFamily = MonoFontFamily
                                        )
                                    }
                                    TextButton(
                                        onClick = { fmViewModel.restoreTrashItems(listOf(item.id)) },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Text("Restore", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = JakartaFontFamily)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDeleteSelectedConfirm) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showDeleteSelectedConfirm = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = { Text("Delete Forever?", fontWeight = FontWeight.Bold, fontFamily = JakartaFontFamily) },
            text = {
                Text(
                    "Permanently delete $count selected item(s) from the Recycle Bin? This cannot be undone.",
                    fontFamily = JakartaFontFamily
                )
            },
            confirmButton = {
                com.hollow.mount.ui.m3e.M3EButton(
                    onClick = {
                        fmViewModel.deleteTrashForever(selectedIds.toList())
                        selectedIds = emptySet()
                        showDeleteSelectedConfirm = false
                    },
                    containerColor = scheme.error,
                    contentColor = scheme.onError
                ) {
                    Text("Delete Forever", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteSelectedConfirm = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }

    if (showEmptyConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyConfirm = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = scheme.surfaceContainerHigh,
            title = { Text("Empty Recycle Bin?", fontWeight = FontWeight.Bold, fontFamily = JakartaFontFamily) },
            text = {
                Text(
                    "Permanently delete all ${trashItems.size} item(s) (${formatBytes(totalTrashBytes)})? This cannot be undone.",
                    fontFamily = JakartaFontFamily
                )
            },
            confirmButton = {
                com.hollow.mount.ui.m3e.M3EButton(
                    onClick = {
                        fmViewModel.emptyTrash()
                        selectedIds = emptySet()
                        showEmptyConfirm = false
                    },
                    containerColor = scheme.error,
                    contentColor = scheme.onError
                ) {
                    Text("Delete All", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showEmptyConfirm = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancel", fontFamily = JakartaFontFamily)
                }
            }
        )
    }
}
