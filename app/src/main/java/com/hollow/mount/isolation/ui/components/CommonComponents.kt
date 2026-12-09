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
 * Properly renders AdaptiveIconDrawable (Android 8–16), BitmapDrawable, VectorDrawable, and LayerDrawable.
 */
object AppIconBitmapCache {
    private val cache = object : LruCache<String, ImageBitmap>(220) {}

    fun getOrDecode(packageName: String, drawable: Drawable?, sizePx: Int = 144): ImageBitmap? {
        if (drawable == null) return null
        val key = "${packageName}_$sizePx"
        cache.get(key)?.let { return it }
        return try {
            val bitmap = if (
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                drawable is android.graphics.drawable.AdaptiveIconDrawable
            ) {
                val out = android.graphics.Bitmap.createBitmap(
                    sizePx,
                    sizePx,
                    android.graphics.Bitmap.Config.ARGB_8888
                )
                val canvas = android.graphics.Canvas(out)
                val pad = sizePx / 4
                val left = -pad
                val top = -pad
                val right = sizePx + pad
                val bottom = sizePx + pad

                drawable.background?.let { bg ->
                    val prevBounds = android.graphics.Rect(bg.bounds)
                    bg.setBounds(left, top, right, bottom)
                    bg.draw(canvas)
                    bg.bounds = prevBounds
                }
                drawable.foreground?.let { fg ->
                    val prevBounds = android.graphics.Rect(fg.bounds)
                    fg.setBounds(left, top, right, bottom)
                    fg.draw(canvas)
                    fg.bounds = prevBounds
                }
                out
            } else {
                drawable.toBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
            }
            val img = bitmap.asImageBitmap()
            cache.put(key, img)
            img
        } catch (_: Throwable) {
            try {
                drawable.toBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
            } catch (_: Throwable) {
                null
            }
        }
    }
}

@Composable
fun rememberAppIconBitmap(packageName: String, drawable: Drawable?, sizePx: Int = 144): ImageBitmap? {
    return remember(packageName, drawable) {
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
 * Renders the geometric Hollow Mount logo (warm off-white outer rounded square, offset dark
 * inner cutout, and grey arch dot flush with the cutout's bottom edge on a #121212 squircle).
 */
@Composable
fun HollowDynamicEmblem(
    iconTheme: HollowIconTheme = HollowIconTheme.DYNAMIC_MATERIAL_YOU,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier
) {
    val bgColor = Color(0xFF121212)
    val outerColor = Color(0xFFF2EFE9)
    val dotColor = Color(0xFF8E9196)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(bgColor)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height

            // 1. Outer warm off-white rounded square (18.75%..81.25%, r = 15.6%)
            val outerLeft = w * 0.1875f
            val outerTop = h * 0.1875f
            val outerSize = w * 0.625f
            val outerRadius = w * 0.156f
            drawRoundRect(
                color = outerColor,
                topLeft = Offset(outerLeft, outerTop),
                size = androidx.compose.ui.geometry.Size(outerSize, outerSize),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(outerRadius, outerRadius)
            )

            // 2. Inner offset dark cutout rounded square (26.5%..65.0%, r = 10.9%)
            val innerLeft = w * 0.265f
            val innerTop = h * 0.265f
            val innerSize = w * 0.385f
            val innerBottom = innerTop + innerSize
            val innerRadius = w * 0.109f
            drawRoundRect(
                color = bgColor,
                topLeft = Offset(innerLeft, innerTop),
                size = androidx.compose.ui.geometry.Size(innerSize, innerSize),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(innerRadius, innerRadius)
            )

            // 3. Inner grey dot / arch flush with the bottom edge of the dark cutout
            val dotLeft = w * 0.416f
            val dotRight = w * 0.578f
            val dotTop = h * 0.478f
            val dotR = w * 0.052f
            val dotPath = Path().apply {
                addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        left = dotLeft,
                        top = dotTop,
                        right = dotRight,
                        bottom = innerBottom,
                        topLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(dotR, dotR),
                        topRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(dotR, dotR),
                        bottomLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius.Zero,
                        bottomRightCornerRadius = androidx.compose.ui.geometry.CornerRadius.Zero
                    )
                )
            }
            drawPath(
                path = dotPath,
                color = dotColor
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
        IsolationMode.SANDBOX_REDIRECT -> Pair(scheme.secondary, "Separate Folder")
        IsolationMode.SHARED_WORKSPACE -> Pair(scheme.primary, "Private Drive")
        IsolationMode.FAKE_EMPTY -> Pair(scheme.tertiary, "Empty Gallery")
        IsolationMode.READ_ONLY -> Pair(LavenderAccent, "View Only")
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
    modifier: Modifier = Modifier,
    imeAction: androidx.compose.ui.text.input.ImeAction = androidx.compose.ui.text.input.ImeAction.Search,
    onSearch: (() -> Unit)? = null
) {
    com.hollow.mount.ui.m3e.M3ESearchBar(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        modifier = modifier,
        imeAction = imeAction,
        onSearch = onSearch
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

