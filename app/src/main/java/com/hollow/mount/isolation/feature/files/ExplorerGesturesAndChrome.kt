package com.hollow.mount.isolation.feature.files

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hollow.mount.isolation.util.formatBytes
import com.hollow.mount.ui.m3e.LocalBottomDockClearance
import com.hollow.mount.ui.m3e.M3ELoadingIndicator
import com.hollow.mount.ui.m3e.M3EMotion
import com.hollow.mount.ui.m3e.M3ESkeletonList
import com.hollow.mount.ui.m3e.m3eGroupPosition
import com.hollow.mount.ui.theme.JakartaFontFamily
import com.hollow.mount.ui.theme.JetBrainsMonoFontFamily as MonoFontFamily
import kotlinx.coroutines.delay

/**
 * Google Photos-style Drag-to-Select modifier modeled on Findex's ExplorerContent:
 * Long-press selects the item under the finger, then dragging selects the contiguous range
 * while smoothly auto-scrolling when the finger approaches the top/bottom edges.
 */
private class DragSelectHolder {
    var anchor = -1
    var base: Set<String> = emptySet()
    var pointer: Offset? = null
    var viewportHeight = 0f
    var autoScrollSpeed by mutableFloatStateOf(0f)
    var lastRangeEnd = -1
}

@Composable
fun Modifier.hollowDragToSelect(
    entries: List<FileEntryItem>,
    selectedPaths: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    keyAt: (Offset) -> Any?,
    scrollBy: suspend (Float) -> Unit
): Modifier {
    val haptics = LocalHapticFeedback.current
    val state = remember { DragSelectHolder() }
    val currentEntries by rememberUpdatedState(entries)
    val currentSelection by rememberUpdatedState(selectedPaths)
    val density = LocalDensity.current
    val edgePx = with(density) { 68.dp.toPx() }
    val maxSpeedPx = with(density) { 18.dp.toPx() }
    val gestureEdgePx = with(density) { 28.dp.toPx() }

    fun indexAt(offset: Offset): Int {
        val key = keyAt(offset) as? String ?: return -1
        return currentEntries.indexOfFirst { it.path == key }
    }

    fun applyRange() {
        val pos = state.pointer ?: return
        val idx = indexAt(pos)
        if (state.anchor < 0 || idx < 0) return
        if (idx != state.lastRangeEnd) {
            state.lastRangeEnd = idx
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        val range = minOf(state.anchor, idx)..maxOf(state.anchor, idx)
        val added = range.map { currentEntries[it].path }
        onSelectionChange(state.base + added)
    }

    LaunchedEffect(state.autoScrollSpeed) {
        while (state.autoScrollSpeed != 0f) {
            scrollBy(state.autoScrollSpeed)
            applyRange()
            delay(16L)
        }
    }

    return this
        .onSizeChanged { state.viewportHeight = it.height.toFloat() }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // Don't hijack Android system back-swipe along screen edges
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
                            state.anchor = -1
                            state.pointer = null
                            state.autoScrollSpeed = 0f
                            state.lastRangeEnd = -1
                        }
                        break
                    }
                    if (!longPressed) {
                        val moved = (change.position - down.position).getDistance()
                        if (moved > touchSlop) {
                            // User is scrolling normally, bail out immediately
                            break
                        }
                        if (change.uptimeMillis - downTime >= longPressTimeout) {
                            longPressed = true
                            state.anchor = startIdx
                            state.lastRangeEnd = startIdx
                            state.base = currentSelection
                            state.pointer = change.position
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            applyRange()
                            change.consume()
                        }
                    } else {
                        change.consume()
                        state.pointer = change.position
                        applyRange()
                        val y = change.position.y
                        val h = state.viewportHeight
                        state.autoScrollSpeed = when {
                            y < edgePx -> -maxSpeedPx * ((edgePx - y) / edgePx).coerceIn(0f, 1f)
                            h > 0f && y > h - edgePx -> maxSpeedPx * ((y - (h - edgePx)) / edgePx).coerceIn(0f, 1f)
                            else -> 0f
                        }
                    }
                }
                state.autoScrollSpeed = 0f
            }
        }
}

fun LazyListState.itemKeyAtOffset(offset: Offset): Any? {
    val y = offset.y.toInt() + layoutInfo.viewportStartOffset
    return layoutInfo.visibleItemsInfo.firstOrNull { info ->
        y in info.offset..(info.offset + info.size)
    }?.key
}

fun LazyGridState.itemKeyAtOffset(offset: Offset): Any? {
    val x = offset.x.toInt()
    val y = offset.y.toInt() + layoutInfo.viewportStartOffset
    return layoutInfo.visibleItemsInfo.firstOrNull { info ->
        x in info.offset.x..(info.offset.x + info.size.width) &&
            y in info.offset.y..(info.offset.y + info.size.height)
    }?.key
}

/**
 * Custom crisp split-pane icon drawn cleanly with Canvas (zero extra icon-pack dependency).
 */
@Composable
fun SplitPaneIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = this.size.minDimension * 0.11f, cap = StrokeCap.Round)
        val pad = this.size.minDimension * 0.14f
        val w = this.size.width - pad * 2f
        val h = this.size.height - pad * 2f
        val r = this.size.minDimension * 0.14f
        drawRoundRect(
            color = tint,
            topLeft = Offset(pad, pad),
            size = Size(w, h),
            cornerRadius = CornerRadius(r, r),
            style = stroke
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width / 2f, pad),
            end = Offset(this.size.width / 2f, this.size.height - pad),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round
        )
    }
}

/**
 * Auto-scrolling breadcrumb strip with long-press-to-copy full path.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AutoScrollingBreadcrumbBar(
    breadcrumbs: List<BreadcrumbSegment>,
    onNavigate: (String) -> Unit,
    onPathCopied: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val rowState = rememberLazyListState()

    LaunchedEffect(breadcrumbs.size, breadcrumbs.lastOrNull()?.absolutePath) {
        if (breadcrumbs.isNotEmpty()) {
            rowState.animateScrollToItem(breadcrumbs.lastIndex)
        }
    }

    LazyRow(
        state = rowState,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth()
    ) {
        itemsIndexed(breadcrumbs, key = { idx, c -> "${idx}_${c.absolutePath}" }) { index, crumb ->
            val isLast = index == breadcrumbs.lastIndex
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .combinedClickable(
                            onClick = { onNavigate(crumb.absolutePath) },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Path", crumb.absolutePath))
                                onPathCopied(crumb.absolutePath)
                            }
                        )
                ) {
                    Surface(
                        color = if (isLast) scheme.primaryContainer.copy(alpha = 0.75f) else Color.Transparent,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = crumb.label,
                            fontSize = 12.5.sp,
                            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isLast) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                            fontFamily = JakartaFontFamily,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }
                if (!isLast) {
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

/**
 * In-app live foreground operation progress banner with Cancel button.
 */
@Composable
fun OperationProgressBanner(
    operation: ActiveFileOperation?,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    AnimatedVisibility(
        visible = operation != null,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier
    ) {
        operation?.let { op ->
            val animatedProgress by animateFloatAsState(
                targetValue = op.progressFraction,
                animationSpec = M3EMotion.fastEffects(),
                label = "op_progress"
            )
            Surface(
                color = scheme.secondaryContainer,
                contentColor = scheme.onSecondaryContainer,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .testTag("banner_active_file_operation")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = op.title,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = scheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontFamily = JakartaFontFamily
                                )
                                if (op.pendingQueueCount > 0) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        color = scheme.primary.copy(alpha = 0.16f),
                                        shape = CircleShape
                                    ) {
                                        Text(
                                            text = "+${op.pendingQueueCount} queued",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.primary,
                                            fontFamily = JakartaFontFamily,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            val subtitle = buildString {
                                if (op.currentItemName.isNotBlank()) {
                                    append(op.currentItemName)
                                }
                                if (op.totalBytes > 0L) {
                                    if (isNotEmpty()) append(" • ")
                                    append("${formatBytes(op.completedBytes)} / ${formatBytes(op.totalBytes)}")
                                } else if (op.totalItems > 0) {
                                    if (isNotEmpty()) append(" • ")
                                    append("${op.completedItems}/${op.totalItems}")
                                }
                            }
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = subtitle,
                                    fontSize = 11.5.sp,
                                    color = scheme.onSecondaryContainer.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontFamily = MonoFontFamily
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${op.percentInt}%",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = scheme.primary,
                            fontFamily = MonoFontFamily
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        TextButton(
                            onClick = onCancel,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.testTag("btn_cancel_active_operation")
                        ) {
                            Text(
                                text = "Cancel",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.error,
                                fontFamily = JakartaFontFamily
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    if (op.totalBytes == 0L && op.totalItems <= 1) {
                        LinearProgressIndicator(
                            color = scheme.primary,
                            trackColor = scheme.onSecondaryContainer.copy(alpha = 0.14f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape)
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            color = scheme.primary,
                            trackColor = scheme.onSecondaryContainer.copy(alpha = 0.14f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Notice banner with optional 1-tap Undo action for soft-deleted Recycle Bin batches.
 */
@Composable
fun NoticeWithUndoBanner(
    message: String?,
    canUndoTrash: Boolean,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    AnimatedVisibility(
        visible = !message.isNullOrBlank(),
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier
    ) {
        Surface(
            color = scheme.primaryContainer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .clickable { onDismiss() }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = if (canUndoTrash) 8.dp else 14.dp, top = 7.dp, bottom = 7.dp)
            ) {
                Text(
                    text = message.orEmpty(),
                    fontSize = 13.sp,
                    color = scheme.onPrimaryContainer,
                    fontFamily = JakartaFontFamily,
                    modifier = Modifier.weight(1f)
                )
                if (canUndoTrash) {
                    Button(
                        onClick = onUndo,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.primary,
                            contentColor = scheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .height(30.dp)
                            .testTag("btn_undo_trash")
                    ) {
                        Text(
                            text = "Undo",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            }
        }
    }
}

/**
 * Multi-Tab strip for the explorer with Quick-Add tab menu (Hollow Drive / Phone Storage) & Dual-Pane toggle.
 */
@Composable
fun ExplorerTabStrip(
    tabs: List<ExplorerTabState>,
    activeIndex: Int,
    isDualPane: Boolean,
    onSelectTab: (Int) -> Unit,
    onCloseTab: (Int) -> Unit,
    onNewTab: (StorageRootType) -> Unit,
    onToggleDualPane: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    var showNewTabMenu by remember { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
    ) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            itemsIndexed(tabs, key = { _, t -> t.id }) { idx, tab ->
                val active = idx == activeIndex
                val bg by animateColorAsState(
                    targetValue = if (active) scheme.primaryContainer else scheme.surfaceContainerHigh,
                    animationSpec = M3EMotion.fastEffects(),
                    label = "tab_bg"
                )
                val fg by animateColorAsState(
                    targetValue = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    animationSpec = M3EMotion.fastEffects(),
                    label = "tab_fg"
                )
                Surface(
                    color = bg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectTab(idx) }
                        .testTag("explorer_tab_$idx")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 12.dp, end = if (tabs.size > 1) 4.dp else 12.dp, top = 8.dp, bottom = 8.dp)
                    ) {
                        Icon(
                            imageVector = if (tab.rootType == StorageRootType.SHARED_STORAGE) Icons.Default.Storage else Icons.Default.Folder,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tab.displayTitle,
                            fontSize = 12.5.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = JakartaFontFamily
                        )
                        if (tabs.size > 1) {
                            Spacer(modifier = Modifier.width(2.dp))
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { onCloseTab(idx) }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close tab",
                                    tint = fg.copy(alpha = 0.8f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            }

            item(key = "add_tab_btn") {
                Box {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable { showNewTabMenu = true }
                            .testTag("btn_add_explorer_tab")
                    ) {
                        Surface(
                            color = scheme.surfaceContainerHigh,
                            shape = CircleShape,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "New tab",
                                    tint = scheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    DropdownMenu(
                        expanded = showNewTabMenu,
                        onDismissRequest = { showNewTabMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("New Hollow Drive tab", fontFamily = JakartaFontFamily) },
                            leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null) },
                            onClick = {
                                showNewTabMenu = false
                                onNewTab(StorageRootType.WORKSPACE)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New Phone Storage tab", fontFamily = JakartaFontFamily) },
                            leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                            onClick = {
                                showNewTabMenu = false
                                onNewTab(StorageRootType.SHARED_STORAGE)
                            }
                        )
                    }
                }
            }
        }

        // Dual-Pane Toggle Pill (>= 48dp min height)
        Surface(
            color = if (isDualPane) scheme.primary else scheme.surfaceContainerHigh,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable { onToggleDualPane() }
                .testTag("btn_toggle_dual_pane")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                SplitPaneIcon(
                    tint = if (isDualPane) scheme.onPrimary else scheme.onSurface,
                    size = 16.dp
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "Split",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDualPane) scheme.onPrimary else scheme.onSurface,
                    fontFamily = JakartaFontFamily
                )
            }
        }
    }
}

/**
 * Adaptive Dual-Pane Split View: Stacked top/bottom on compact screens (<600dp),
 * side-by-side left/right on wide screens (>=600dp).
 */
@Composable
fun DualPaneExplorerContent(
    uiState: FileManagerUiState,
    fmViewModel: FileManagerViewModel,
    onOpenEntry: (FileEntryItem, Boolean) -> Unit,
    onPathCopied: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val secondary = uiState.secondaryPane ?: return
    val primaryTab = ExplorerTabState(
        id = uiState.activeTabId,
        rootType = uiState.activeRoot,
        separateDrivePkg = uiState.activeSeparateDrivePkg,
        driveTitle = uiState.activeDriveTitle,
        rootPath = uiState.rootPath,
        currentPath = uiState.currentPath,
        breadcrumbs = uiState.breadcrumbs,
        entries = uiState.entries,
        itemsPath = uiState.itemsPath,
        isLoading = uiState.isLoading,
        errorMessage = uiState.errorMessage
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(bottom = 8.dp)
            .testTag("dual_pane_left_right_row")
    ) {
        val isWide = maxWidth >= 600.dp
        if (isWide) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                DualPanePanel(
                    pane = primaryTab,
                    fmViewModel = fmViewModel,
                    selectedPaths = uiState.selectedPaths,
                    isActive = uiState.activePane == 0,
                    isRightPane = false,
                    onFocus = { fmViewModel.setActivePane(0) },
                    onSwitchRoot = { fmViewModel.switchStorageRoot(it) },
                    onNavigate = { fmViewModel.navigateToPath(it) },
                    onUp = { fmViewModel.navigateUp() },
                    onToggleSelect = { fmViewModel.toggleSelection(it) },
                    onClearSelect = { fmViewModel.clearSelection() },
                    onCopyToOther = { fmViewModel.transferToOtherPane(uiState.selectedPaths.toList(), fromSecondary = false, move = false) },
                    onMoveToOther = { fmViewModel.transferToOtherPane(uiState.selectedPaths.toList(), fromSecondary = false, move = true) },
                    onTrashSelected = { fmViewModel.moveEntriesToTrash(uiState.selectedPaths.toList()) },
                    onOpenEntry = { onOpenEntry(it, false) },
                    onPathCopied = onPathCopied,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("dual_pane_left")
                )
                DualPanePanel(
                    pane = secondary,
                    fmViewModel = fmViewModel,
                    selectedPaths = uiState.secondarySelectedPaths,
                    isActive = uiState.activePane == 1,
                    isRightPane = true,
                    onFocus = { fmViewModel.setActivePane(1) },
                    onSwitchRoot = { fmViewModel.switchSecondaryRoot(it) },
                    onNavigate = { fmViewModel.navigateSecondaryTo(it) },
                    onUp = { fmViewModel.navigateSecondaryUp() },
                    onToggleSelect = { fmViewModel.toggleSecondarySelection(it) },
                    onClearSelect = { fmViewModel.clearSecondarySelection() },
                    onCopyToOther = { fmViewModel.transferToOtherPane(uiState.secondarySelectedPaths.toList(), fromSecondary = true, move = false) },
                    onMoveToOther = { fmViewModel.transferToOtherPane(uiState.secondarySelectedPaths.toList(), fromSecondary = true, move = true) },
                    onTrashSelected = { fmViewModel.moveEntriesToTrash(uiState.secondarySelectedPaths.toList()) },
                    onOpenEntry = { onOpenEntry(it, true) },
                    onPathCopied = onPathCopied,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("dual_pane_right")
                )
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                DualPanePanel(
                    pane = primaryTab,
                    fmViewModel = fmViewModel,
                    selectedPaths = uiState.selectedPaths,
                    isActive = uiState.activePane == 0,
                    isRightPane = false,
                    onFocus = { fmViewModel.setActivePane(0) },
                    onSwitchRoot = { fmViewModel.switchStorageRoot(it) },
                    onNavigate = { fmViewModel.navigateToPath(it) },
                    onUp = { fmViewModel.navigateUp() },
                    onToggleSelect = { fmViewModel.toggleSelection(it) },
                    onClearSelect = { fmViewModel.clearSelection() },
                    onCopyToOther = { fmViewModel.transferToOtherPane(uiState.selectedPaths.toList(), fromSecondary = false, move = false) },
                    onMoveToOther = { fmViewModel.transferToOtherPane(uiState.selectedPaths.toList(), fromSecondary = false, move = true) },
                    onTrashSelected = { fmViewModel.moveEntriesToTrash(uiState.selectedPaths.toList()) },
                    onOpenEntry = { onOpenEntry(it, false) },
                    onPathCopied = onPathCopied,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("dual_pane_left")
                )
                DualPanePanel(
                    pane = secondary,
                    fmViewModel = fmViewModel,
                    selectedPaths = uiState.secondarySelectedPaths,
                    isActive = uiState.activePane == 1,
                    isRightPane = true,
                    onFocus = { fmViewModel.setActivePane(1) },
                    onSwitchRoot = { fmViewModel.switchSecondaryRoot(it) },
                    onNavigate = { fmViewModel.navigateSecondaryTo(it) },
                    onUp = { fmViewModel.navigateSecondaryUp() },
                    onToggleSelect = { fmViewModel.toggleSecondarySelection(it) },
                    onClearSelect = { fmViewModel.clearSecondarySelection() },
                    onCopyToOther = { fmViewModel.transferToOtherPane(uiState.secondarySelectedPaths.toList(), fromSecondary = true, move = false) },
                    onMoveToOther = { fmViewModel.transferToOtherPane(uiState.secondarySelectedPaths.toList(), fromSecondary = true, move = true) },
                    onTrashSelected = { fmViewModel.moveEntriesToTrash(uiState.secondarySelectedPaths.toList()) },
                    onOpenEntry = { onOpenEntry(it, true) },
                    onPathCopied = onPathCopied,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("dual_pane_right")
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DualPanePanel(
    pane: ExplorerTabState,
    fmViewModel: FileManagerViewModel,
    selectedPaths: Set<String>,
    isActive: Boolean,
    isRightPane: Boolean,
    onFocus: () -> Unit,
    onSwitchRoot: (StorageRootType) -> Unit,
    onNavigate: (String) -> Unit,
    onUp: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onClearSelect: () -> Unit,
    onCopyToOther: () -> Unit,
    onMoveToOther: () -> Unit,
    onTrashSelected: () -> Unit,
    onOpenEntry: (FileEntryItem) -> Unit,
    onPathCopied: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    var showRootMenu by remember { mutableStateOf(false) }
    val canGoUp = pane.currentPath != pane.rootPath
    val shortRootLabel = when {
        pane.rootType == StorageRootType.SHARED_STORAGE -> "Phone"
        !pane.separateDrivePkg.isNullOrBlank() -> pane.driveTitle.take(10)
        else -> "Hollow"
    }
    val transferArrow = if (isRightPane) "←" else "→"

    Surface(
        color = scheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) scheme.primary else scheme.outlineVariant.copy(alpha = 0.38f)
        ),
        modifier = modifier.clickable { onFocus() }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact MT-Manager-style Pane Header
            if (selectedPaths.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(scheme.primaryContainer)
                        .padding(horizontal = 6.dp, vertical = 5.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "${selectedPaths.size} selected",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = scheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = JakartaFontFamily,
                            modifier = Modifier.padding(start = 2.dp)
                        )
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { onClearSelect() }
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Clear selection",
                                tint = scheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Surface(
                            color = scheme.primary,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onCopyToOther() }
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp)
                            ) {
                                Text(
                                    text = if (isRightPane) "$transferArrow Copy" else "Copy $transferArrow",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = scheme.onPrimary,
                                    maxLines = 1,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                        }
                        Surface(
                            color = scheme.surface,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onMoveToOther() }
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp)
                            ) {
                                Text(
                                    text = if (isRightPane) "$transferArrow Move" else "Move $transferArrow",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = scheme.primary,
                                    maxLines = 1,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                        }
                        Surface(
                            color = scheme.errorContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onTrashSelected() }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Move to Recycle Bin",
                                    tint = scheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (isActive) scheme.primaryContainer.copy(alpha = 0.24f)
                            else scheme.surfaceContainer
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box {
                            Surface(
                                color = if (isActive) scheme.primary else scheme.primaryContainer.copy(alpha = 0.8f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onFocus(); showRootMenu = true }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (pane.rootType == StorageRootType.SHARED_STORAGE) Icons.Default.Storage else Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = if (isActive) scheme.onPrimary else scheme.onPrimaryContainer,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = shortRootLabel,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isActive) scheme.onPrimary else scheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontFamily = JakartaFontFamily
                                    )
                                }
                            }
                            DropdownMenu(expanded = showRootMenu, onDismissRequest = { showRootMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Hollow Drive", fontFamily = JakartaFontFamily) },
                                    leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null) },
                                    onClick = { showRootMenu = false; onSwitchRoot(StorageRootType.WORKSPACE) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Phone Storage", fontFamily = JakartaFontFamily) },
                                    leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                                    onClick = { showRootMenu = false; onSwitchRoot(StorageRootType.SHARED_STORAGE) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        if (canGoUp) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable { onFocus(); onUp() }
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Parent folder",
                                    tint = scheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    AutoScrollingBreadcrumbBar(
                        breadcrumbs = pane.breadcrumbs,
                        onNavigate = { onFocus(); onNavigate(it) },
                        onPathCopied = onPathCopied,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = scheme.outlineVariant.copy(alpha = 0.45f)
            )

            // Pane File List
            val dockClearance = LocalBottomDockClearance.current
            when {
                pane.isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp)
                    ) {
                        M3ESkeletonList(count = 5)
                    }
                }
                pane.errorMessage != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = pane.errorMessage,
                            fontSize = 11.5.sp,
                            color = scheme.onSurfaceVariant,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
                pane.entries.isEmpty() && !canGoUp -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Empty",
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariant,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = dockClearance + 24.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        // Classic MT Manager ".." parent directory row
                        if (canGoUp) {
                            item(key = "parent_up_row") {
                                Surface(
                                    color = scheme.surfaceContainerHigh.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            onFocus()
                                            onUp()
                                        }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(26.dp)
                                                .clip(RoundedCornerShape(7.dp))
                                                .background(scheme.surfaceVariant)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                                contentDescription = "Up one level",
                                                tint = scheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "..",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = scheme.onSurface,
                                            fontFamily = MonoFontFamily
                                        )
                                    }
                                }
                            }
                        }

                        if (pane.entries.isEmpty()) {
                            item(key = "empty_subfolder") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 24.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Empty folder",
                                        fontSize = 11.5.sp,
                                        color = scheme.onSurfaceVariant,
                                        fontFamily = JakartaFontFamily
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(pane.entries, key = { _, e -> e.path }) { idx, entry ->
                                DualPaneFileRow(
                                    entry = entry,
                                    index = idx,
                                    totalCount = pane.entries.size,
                                    isSelected = entry.path in selectedPaths,
                                    fmViewModel = fmViewModel,
                                    onClick = {
                                        onFocus()
                                        if (selectedPaths.isNotEmpty()) {
                                            onToggleSelect(entry.path)
                                        } else {
                                            onOpenEntry(entry)
                                        }
                                    },
                                    onLongClick = {
                                        onFocus()
                                        onToggleSelect(entry.path)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DualPaneFileRow(
    entry: FileEntryItem,
    index: Int,
    totalCount: Int,
    isSelected: Boolean,
    fmViewModel: FileManagerViewModel,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val pos = m3eGroupPosition(index, totalCount)
    val radiusTop = if (pos == com.hollow.mount.ui.m3e.M3EGroupPosition.TOP || pos == com.hollow.mount.ui.m3e.M3EGroupPosition.SINGLE) 12.dp else 4.dp
    val radiusBot = if (pos == com.hollow.mount.ui.m3e.M3EGroupPosition.BOTTOM || pos == com.hollow.mount.ui.m3e.M3EGroupPosition.SINGLE) 12.dp else 4.dp
    val shape = RoundedCornerShape(
        topStart = radiusTop,
        topEnd = radiusTop,
        bottomStart = radiusBot,
        bottomEnd = radiusBot
    )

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

    val shouldThumb = remember(entry.path, entry.category, entry.extension) {
        FileThumbnailEngine.shouldLoadThumbnail(entry)
    }
    val initialThumb = remember(entry.path, entry.lastModified) {
        if (shouldThumb) FileThumbnailEngine.peekMemory(entry, 96)?.asImageBitmap() else null
    }
    val thumb by produceState<ImageBitmap?>(initialValue = initialThumb, entry.path, entry.lastModified) {
        if (shouldThumb && value == null) {
            value = fmViewModel.loadEntryThumbnail(entry, maxSidePx = 96)?.asImageBitmap()
        }
    }

    Surface(
        color = if (isSelected) scheme.primaryContainer.copy(alpha = 0.6f) else scheme.surface,
        shape = shape,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (isSelected) scheme.primary else tint.copy(alpha = 0.14f))
            ) {
                when {
                    isSelected -> {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected",
                            tint = scheme.onPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    thumb != null -> {
                        Image(
                            bitmap = thumb!!,
                            contentDescription = entry.name,
                            contentScale = if (entry.category == FileCategory.APK) ContentScale.Fit else ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    else -> {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
                val sub = if (entry.isDirectory) {
                    if (entry.childCount >= 0) "${entry.childCount} items" else "Folder"
                } else {
                    formatBytes(entry.sizeBytes)
                }
                Text(
                    text = sub,
                    fontSize = 10.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = MonoFontFamily
                )
            }
        }
    }
}

