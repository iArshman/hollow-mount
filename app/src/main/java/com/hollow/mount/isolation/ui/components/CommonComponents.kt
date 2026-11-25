package com.hollow.mount.isolation.ui.components

import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.hollow.mount.isolation.model.HollowIconTheme
import com.hollow.mount.isolation.model.IsolationMode
import com.hollow.mount.ui.theme.JakartaFontFamily
import com.hollow.mount.ui.theme.LavenderAccent

/**
 * Global in-memory LRU cache for decoded app launcher icons so LazyColumn scrolling stays 120fps.
 */
object AppIconBitmapCache {
    private val cache = object : LruCache<String, ImageBitmap>(180) {}

    fun getOrDecode(packageName: String, drawable: Drawable?, sizePx: Int = 96): ImageBitmap? {
        if (drawable == null) return null
        cache.get(packageName)?.let { return it }
        return try {
            val bmp = drawable.toBitmap(sizePx, sizePx).asImageBitmap()
            cache.put(packageName, bmp)
            bmp
        } catch (_: Throwable) {
            null
        }
    }
}

@Composable
fun rememberAppIconBitmap(packageName: String, drawable: Drawable?, sizePx: Int = 96): ImageBitmap? {
    return remember(packageName) {
        AppIconBitmapCache.getOrDecode(packageName, drawable, sizePx)
    }
}

private data class EmblemPalette(
    val bgColors: List<Color>,
    val rimColors: List<Color>,
    val ringColors: List<Color>,
    val coreColor: Color
)

/**
 * Renders the upgraded Hollow Eclipse & Hexagonal Vault emblem dynamically.
 */
@Composable
fun HollowDynamicEmblem(
    iconTheme: HollowIconTheme = HollowIconTheme.DYNAMIC_MATERIAL_YOU,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val palette = when (iconTheme) {
        HollowIconTheme.DYNAMIC_MATERIAL_YOU -> EmblemPalette(
            bgColors = listOf(Color(0xFF0A0E17), Color(0xFF111827)),
            rimColors = listOf(scheme.primary, scheme.tertiary),
            ringColors = listOf(scheme.primary, Color(0xFF38BDF8)),
            coreColor = Color(0xFF7DD3FC)
        )
        HollowIconTheme.CYBER_ECLIPSE -> EmblemPalette(
            bgColors = listOf(Color(0xFF060B18), Color(0xFF111C38)),
            rimColors = listOf(Color(0xFF00F0FF), Color(0xFF6366F1)),
            ringColors = listOf(Color(0xFF00F5D4), Color(0xFF00BBF9)),
            coreColor = Color(0xFF00F5D4)
        )
        HollowIconTheme.CRIMSON_VOID -> EmblemPalette(
            bgColors = listOf(Color(0xFF0B0508), Color(0xFF2A0D18)),
            rimColors = listOf(Color(0xFFFF2E63), Color(0xFFFB923C)),
            ringColors = listOf(Color(0xFFFF2E63), Color(0xFFE11D48)),
            coreColor = Color(0xFFFFE4E6)
        )
        HollowIconTheme.OBSIDIAN_MINIMAL -> EmblemPalette(
            bgColors = listOf(Color(0xFF0A0E17), Color(0xFF131B2E)),
            rimColors = listOf(Color(0xFFE2E8F0), Color(0xFF94A3B8)),
            ringColors = listOf(Color(0xFF38BDF8), Color(0xFF00F0FF)),
            coreColor = Color(0xFF7DD3FC)
        )
    }
    val (bgColors, rimColors, ringColors, coreColor) = palette

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.30f))
            .background(Brush.linearGradient(bgColors))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f

            // Outer Shield Crest
            val shieldPath = Path().apply {
                moveTo(cx, h * 0.14f)
                lineTo(w * 0.82f, h * 0.31f)
                lineTo(w * 0.78f, h * 0.63f)
                lineTo(cx, h * 0.87f)
                lineTo(w * 0.22f, h * 0.63f)
                lineTo(w * 0.18f, h * 0.31f)
                close()
            }

            drawPath(
                path = shieldPath,
                color = bgColors.last().copy(alpha = 0.85f)
            )
            drawPath(
                path = shieldPath,
                brush = Brush.linearGradient(rimColors),
                style = Stroke(
                    width = w * 0.06f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // Glowing Hollow Ring inside Shield
            drawCircle(
                brush = Brush.linearGradient(ringColors),
                radius = w * 0.21f,
                center = Offset(cx, cy),
                style = Stroke(width = w * 0.055f)
            )

            // Keyhole Core (Circle + Trapezoid Stem)
            drawCircle(
                color = coreColor,
                radius = w * 0.065f,
                center = Offset(cx, cy - h * 0.03f)
            )
            val keyholeStem = Path().apply {
                moveTo(cx - w * 0.035f, cy - h * 0.01f)
                lineTo(cx + w * 0.035f, cy - h * 0.01f)
                lineTo(cx + w * 0.052f, cy + h * 0.11f)
                lineTo(cx - w * 0.052f, cy + h * 0.11f)
                close()
            }
            drawPath(
                path = keyholeStem,
                color = coreColor
            )
        }
    }
}

@Composable
fun StatusBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = CircleShape,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.5.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = text,
                color = color,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = JakartaFontFamily,
                softWrap = false,
                maxLines = 1
            )
        }
    }
}

@Composable
fun ModeBadge(mode: IsolationMode) {
    val scheme = MaterialTheme.colorScheme
    val (color, label) = when (mode) {
        IsolationMode.SANDBOX_REDIRECT -> Pair(scheme.secondary, "Per-App Sandbox")
        IsolationMode.SHARED_WORKSPACE -> Pair(scheme.primary, "Hollow Workspace")
        IsolationMode.FAKE_EMPTY -> Pair(scheme.tertiary, "Hide Photos")
        IsolationMode.READ_ONLY -> Pair(LavenderAccent, "Read-Only")
    }
    StatusBadge(text = label, color = color)
}

@Composable
fun ProSegmentedTabRow(
    options: List<Pair<String, ImageVector?>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    com.hollow.mount.ui.m3e.M3EConnectedButtonGroup(
        items = options.mapIndexed { idx, pair -> idx to pair.first },
        selected = selectedIndex,
        onSelect = onSelect,
        modifier = modifier
    )
}

@Composable
fun DecryptedPreviewDialog(
    title: String,
    content: String,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val scheme = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = scheme.surfaceContainerHigh,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(scheme.primaryContainer)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = title.substringAfterLast('/'),
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = JakartaFontFamily,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "Safe Folder note",
                        fontSize = 11.5.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(scheme.surfaceContainerLow)
                        .padding(14.dp)
                ) {
                    Text(
                        text = content,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = scheme.onSurface,
                        fontFamily = JakartaFontFamily
                    )
                }
            }
        },
        confirmButton = {
            com.hollow.mount.ui.m3e.M3EButton(
                onClick = {
                    clipboard.setText(AnnotatedString(content))
                    onDismiss()
                }
            ) {
                Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Copy", fontSize = 13.sp, fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
            }
        }
    )
}

/** Material 3 Expressive Full-Pill Search Bar delegate. */
@Composable
fun VercelSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    com.hollow.mount.ui.m3e.M3ESearchBar(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        modifier = modifier
    )
}

/** Material 3 Expressive standalone top bar delegate (zero double headers). */
@Composable
fun VercelScreenTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backTestTag: String? = null,
    actions: @Composable () -> Unit = {}
) {
    com.hollow.mount.ui.m3e.M3ETopAppBar(
        title = title,
        subtitle = subtitle,
        onBack = onBack,
        backTestTag = backTestTag,
        actions = { actions() }
    )
}

