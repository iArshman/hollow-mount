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
            bgColors = listOf(scheme.primaryContainer, scheme.secondaryContainer),
            rimColors = listOf(scheme.primary, scheme.tertiary),
            ringColors = listOf(scheme.primary, scheme.tertiary),
            coreColor = scheme.onPrimaryContainer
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
            bgColors = listOf(Color(0xFF0A0A0C), Color(0xFF18181C)),
            rimColors = listOf(Color(0xFFE2E8F0), Color(0xFF94A3B8)),
            ringColors = listOf(Color(0xFFF8FAFC), Color(0xFFCBD5E1)),
            coreColor = Color(0xFF38BDF8)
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

            val hexRadius = w * 0.38f
            val hexPath = Path().apply {
                moveTo(cx, cy - hexRadius)
                lineTo(cx + hexRadius * 0.866f, cy - hexRadius * 0.5f)
                lineTo(cx + hexRadius * 0.866f, cy + hexRadius * 0.5f)
                lineTo(cx, cy + hexRadius)
                lineTo(cx - hexRadius * 0.866f, cy + hexRadius * 0.5f)
                lineTo(cx - hexRadius * 0.866f, cy - hexRadius * 0.5f)
                close()
            }

            drawPath(
                path = hexPath,
                color = bgColors.first().copy(alpha = 0.75f)
            )
            drawPath(
                path = hexPath,
                brush = Brush.linearGradient(rimColors),
                style = Stroke(
                    width = w * 0.055f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            drawCircle(
                brush = Brush.linearGradient(ringColors),
                radius = w * 0.24f,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = bgColors.first(),
                radius = w * 0.17f,
                center = Offset(cx + w * 0.038f, cy - h * 0.01f)
            )

            drawCircle(
                color = coreColor,
                radius = w * 0.055f,
                center = Offset(cx - w * 0.06f, cy - h * 0.015f)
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
        color = color.copy(alpha = 0.12f),
        shape = RoundedCornerShape(6.dp),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = text,
                color = color,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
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
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEachIndexed { index, (label, icon) ->
                val selected = selectedIndex == index
                val bgColor = if (selected) scheme.primary else Color.Transparent
                val contentColor = if (selected) scheme.onPrimary else scheme.onSurfaceVariant
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(bgColor)
                        .clickable { onSelect(index) }
                        .padding(vertical = 9.dp, horizontal = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (icon != null) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                        }
                        Text(
                            text = label,
                            color = contentColor,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            }
        }
    }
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
        shape = RoundedCornerShape(22.dp),
        containerColor = scheme.surface,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(scheme.primaryContainer)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = title.substringAfterLast('/'),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = JakartaFontFamily,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "Safe Folder note",
                        fontSize = 11.sp,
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
                        .clip(RoundedCornerShape(14.dp))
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
            Button(
                onClick = {
                    clipboard.setText(AnnotatedString(content))
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = scheme.primary,
                    contentColor = scheme.onPrimary
                ),
                shape = RoundedCornerShape(50)
            ) {
                Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Copy", fontFamily = JakartaFontFamily, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = scheme.onSurfaceVariant, fontFamily = JakartaFontFamily)
            }
        }
    )
}

/**
 * Compact 40dp Vercel-style monochrome search field replacing bulky 56dp Material OutlinedTextField.
 */
@Composable
fun VercelSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surfaceContainerLow,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = modifier.height(40.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f)
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 13.sp,
                        color = scheme.onSurfaceVariant,
                        fontFamily = JakartaFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = scheme.onSurface,
                        fontSize = 13.sp,
                        fontFamily = JakartaFontFamily,
                        fontWeight = FontWeight.Normal
                    ),
                    cursorBrush = SolidColor(scheme.primary),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (value.isNotEmpty()) {
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { onValueChange("") }
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

/**
 * Single dedicated Vercel-grade top app bar for standalone screens (Files, Settings, Terminal)
 * with status-bar inset support and crisp 0.5dp hairline divider — prevents double headers.
 */
@Composable
fun VercelScreenTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backTestTag: String? = null,
    actions: @Composable () -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(scheme.background)
            .statusBarsPadding()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                if (onBack != null) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(40.dp)
                            .then(if (backTestTag != null) Modifier.testTag(backTestTag) else Modifier)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = scheme.onBackground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                } else {
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.25).sp,
                        color = scheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            fontSize = 11.sp,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                actions()
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = scheme.outlineVariant.copy(alpha = 0.7f)
        )
    }
}

