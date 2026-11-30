package com.hollow.mount.ui.m3e

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hollow.mount.ui.theme.JakartaFontFamily
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Position of an item inside a Material 3 Expressive connected/magnetic list group. */
enum class M3EGroupPosition {
    SINGLE,
    TOP,
    MIDDLE,
    BOTTOM
}

fun m3eGroupPosition(index: Int, count: Int): M3EGroupPosition = when {
    count <= 1 -> M3EGroupPosition.SINGLE
    index == 0 -> M3EGroupPosition.TOP
    index == count - 1 -> M3EGroupPosition.BOTTOM
    else -> M3EGroupPosition.MIDDLE
}

/**
 * Computes spring-morphed Material 3 Expressive connected corners.
 * Outer edges use generous 22dp radius; adjacent inner edges tighten to 6dp for magnetic grouping;
 * pressing an item smoothly morphs its corners with expressive spring bounce.
 */
@Composable
fun rememberM3EGroupedShape(
    position: M3EGroupPosition,
    pressed: Boolean = false,
    outerRadius: Dp = 22.dp,
    innerRadius: Dp = 6.dp,
    pressedRadius: Dp = 14.dp
): Shape {
    val topTarget = when {
        pressed -> pressedRadius
        position == M3EGroupPosition.SINGLE || position == M3EGroupPosition.TOP -> outerRadius
        else -> innerRadius
    }
    val bottomTarget = when {
        pressed -> pressedRadius
        position == M3EGroupPosition.SINGLE || position == M3EGroupPosition.BOTTOM -> outerRadius
        else -> innerRadius
    }
    val top by animateDpAsState(topTarget, M3EMotion.spatialDpFast, label = "m3e_top_corner")
    val bottom by animateDpAsState(bottomTarget, M3EMotion.spatialDpFast, label = "m3e_bottom_corner")
    return RoundedCornerShape(
        topStart = top,
        topEnd = top,
        bottomStart = bottom,
        bottomEnd = bottom
    )
}

/**
 * Material 3 Expressive tactile connected container card with spring press-scale & corner morphing.
 */
@Composable
fun M3EGroupedCard(
    position: M3EGroupPosition,
    onClick: (() -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color? = null,
    outerRadius: Dp = 22.dp,
    innerRadius: Dp = 6.dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shape = rememberM3EGroupedShape(
        position = position,
        pressed = pressed && onClick != null,
        outerRadius = outerRadius,
        innerRadius = innerRadius
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.985f else 1f,
        animationSpec = M3EMotion.spatialFloatFast,
        label = "m3e_card_scale"
    )
    val animatedBg by animateColorAsState(
        targetValue = containerColor,
        animationSpec = M3EMotion.fastEffects(),
        label = "m3e_card_bg"
    )

    Surface(
        color = animatedBg,
        shape = shape,
        border = borderColor?.let { BorderStroke(0.75.dp, it) },
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = ripple(),
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
    ) {
        content()
    }
}

/**
 * Material 3 Expressive Button — full pill that morphs smoothly into a squircle (12dp) on press
 * with spring physics bounce.
 */
@Composable
fun M3EButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed && enabled) 11.dp else 24.dp,
        animationSpec = M3EMotion.spatialDpFast,
        label = "m3e_btn_corner"
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = M3EMotion.spatialFloatFast,
        label = "m3e_btn_scale"
    )
    val shape = RoundedCornerShape(corner)
    val bg by animateColorAsState(
        targetValue = if (enabled) containerColor else containerColor.copy(alpha = 0.38f),
        animationSpec = M3EMotion.fastEffects(),
        label = "m3e_btn_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (enabled) contentColor else contentColor.copy(alpha = 0.55f),
        animationSpec = M3EMotion.fastEffects(),
        label = "m3e_btn_fg"
    )

    Surface(
        color = bg,
        contentColor = fg,
        shape = shape,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(color = fg),
                onClick = onClick
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

/**
 * Material 3 Expressive Tonal Icon Button — circular tonal surface that morphs into a soft squircle on press.
 */
@Composable
fun M3ETonalIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed) 12.dp else size / 2,
        animationSpec = M3EMotion.spatialDpFast,
        label = "m3e_icon_btn_corner"
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = M3EMotion.spatialFloatFast,
        label = "m3e_icon_btn_scale"
    )
    val shape = RoundedCornerShape(corner)
    val touchSize = maxOf(size, 48.dp)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = touchSize, minHeight = touchSize)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = false, radius = touchSize / 2),
                onClick = onClick
            )
    ) {
        Surface(
            color = containerColor,
            contentColor = contentColor,
            shape = shape,
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = contentColor,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }
}

/**
 * Material 3 Expressive Connected Button Group.
 * Connected segments share 6dp inner corners and 20dp outer caps; the selected segment morphs
 * smoothly into a full 20dp pill with high-emphasis contrast and spring bounce.
 */
@Composable
fun <T> M3EConnectedButtonGroup(
    items: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val isDense = items.size >= 5
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        items.forEachIndexed { index, (value, label) ->
            val isSelected = value == selected
            val interactionSource = remember { MutableInteractionSource() }
            val pressed by interactionSource.collectIsPressedAsState()

            val startCornerTarget = when {
                isSelected -> 20.dp
                pressed -> 14.dp
                index == 0 -> 20.dp
                else -> 6.dp
            }
            val endCornerTarget = when {
                isSelected -> 20.dp
                pressed -> 14.dp
                index == items.lastIndex -> 20.dp
                else -> 6.dp
            }
            val startCorner by animateDpAsState(startCornerTarget, M3EMotion.spatialDpFast, label = "seg_start")
            val endCorner by animateDpAsState(endCornerTarget, M3EMotion.spatialDpFast, label = "seg_end")
            val bg by animateColorAsState(
                targetValue = if (isSelected) scheme.primary else scheme.surfaceContainerHigh,
                animationSpec = M3EMotion.fastEffects(),
                label = "seg_bg"
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) scheme.onPrimary else scheme.onSurfaceVariant,
                animationSpec = M3EMotion.fastEffects(),
                label = "seg_fg"
            )
            val scale by animateFloatAsState(
                targetValue = if (pressed) 0.96f else 1f,
                animationSpec = M3EMotion.spatialFloatFast,
                label = "seg_scale"
            )

            val shape = RoundedCornerShape(
                topStart = startCorner,
                bottomStart = startCorner,
                topEnd = endCorner,
                bottomEnd = endCorner
            )

            val baseWeight = when {
                isDense && label.length >= 6 -> 1.16f
                isDense && label.length <= 3 -> 0.84f
                else -> 1f
            }

            Surface(
                color = bg,
                shape = shape,
                modifier = Modifier
                    .weight(if (isSelected) baseWeight * 1.06f else baseWeight)
                    .height(48.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(shape)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = ripple(),
                        onClick = { onSelect(value) }
                    )
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = if (isDense) 3.dp else 6.dp)
                ) {
                    Text(
                        text = label,
                        fontSize = if (isDense) 12.sp else 13.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = fg,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        fontFamily = JakartaFontFamily
                    )
                }
            }
        }
    }
}

/**
 * Material 3 Expressive Full-Pill Search Bar (46dp height, tonal container, smooth clear button).
 */
@Composable
fun M3ESearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surfaceContainerHigh,
        shape = RoundedCornerShape(25.dp),
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f)
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 15.sp,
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
                        fontSize = 15.sp,
                        fontFamily = JakartaFontFamily,
                        fontWeight = FontWeight.Normal
                    ),
                    cursorBrush = SolidColor(scheme.primary),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            AnimatedVisibility(
                visible = value.isNotEmpty(),
                enter = fadeIn(M3EMotion.fastEffects()) + scaleIn(M3EMotion.fastSpatial()),
                exit = fadeOut(M3EMotion.fastEffects()) + scaleOut(M3EMotion.fastSpatial())
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable { onValueChange("") }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(scheme.surfaceContainerHighest)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear",
                            tint = scheme.onSurface,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Material 3 Expressive Top App Bar — tonal morphing back button, expressive display title,
 * clean status-bar inset handling, zero heavy borders.
 */
@Composable
fun M3ETopAppBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backTestTag: String? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .background(scheme.background)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            if (onBack != null) {
                M3ETonalIconButton(
                    onClick = onBack,
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    size = 40.dp,
                    iconSize = 19.dp,
                    modifier = if (backTestTag != null) Modifier.testTag(backTestTag) else Modifier
                )
                Spacer(modifier = Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.35).sp,
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontFamily = JakartaFontFamily
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 13.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = actions
        )
    }
}

/**
 * Signature Material 3 Expressive Section Header with optional pill badge and trailing action.
 */
@Composable
fun M3ESectionHeader(
    title: String,
    countBadge: String? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.1.sp,
                color = scheme.primary,
                fontFamily = JakartaFontFamily
            )
            if (countBadge != null) {
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = scheme.primaryContainer,
                    shape = CircleShape
                ) {
                    Text(
                        text = countBadge,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onPrimaryContainer,
                        fontFamily = JakartaFontFamily,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp)
                    )
                }
            }
        }
        if (trailing != null) {
            trailing()
        }
    }
}

/**
 * Signature Material 3 Expressive Morphing Polygon Loading Indicator.
 * Smoothly rotates and morphs between an 8-scallop cookie, 4-lobe clover, and rounded squircle
 * inside a subtle tonal container (inspired directly by Android 16 M3E ContainedLoadingIndicator).
 */
@Composable
fun M3ELoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    contained: Boolean = true,
    color: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer
) {
    val transition = rememberInfiniteTransition(label = "m3e_loader")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "m3e_loader_rot"
    )
    val morphPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1300, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "m3e_loader_morph"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .then(
                if (contained) {
                    Modifier
                        .clip(CircleShape)
                        .background(containerColor)
                } else {
                    Modifier
                }
            )
    ) {
        Canvas(modifier = Modifier.size(if (contained) size * 0.56f else size)) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val baseRadius = this.size.minDimension * 0.42f
            // Morph smoothly between 4-lobe clover and 6-scallop soft flower
            val lobesA = 4f
            val lobesB = 8f
            val ampA = 0.22f * (1f - morphPhase)
            val ampB = 0.14f * morphPhase
            val path = Path()
            val steps = 72
            for (i in 0..steps) {
                val theta = (i.toFloat() / steps) * (2f * PI.toFloat())
                val r = baseRadius * (1f + ampA * cos(lobesA * theta) + ampB * cos(lobesB * theta))
                val x = cx + r * cos(theta)
                val y = cy + r * sin(theta)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            rotate(degrees = rotation) {
                drawPath(path = path, color = color)
            }
        }
    }
}

/**
 * Material 3 Expressive Extended FAB — soft 20dp squircle that morphs to 13dp with spring bounce on press.
 */
@Composable
fun M3EExtendedFab(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed) 13.dp else 20.dp,
        animationSpec = M3EMotion.spatialDpFast,
        label = "m3e_fab_corner"
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = M3EMotion.spatialFloatFast,
        label = "m3e_fab_scale"
    )
    val shape = RoundedCornerShape(corner)

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = shape,
        shadowElevation = 4.dp,
        tonalElevation = 3.dp,
        modifier = modifier
            .height(52.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 18.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                fontFamily = JakartaFontFamily
            )
        }
    }
}

/**
 * Item model for the Material 3 Expressive Floating Expandable Navigation Bar.
 */
data class M3EFloatingNavItem<T>(
    val route: T,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector = selectedIcon,
    val testTag: String? = null
)

/**
 * Material 3 Expressive Floating Expandable Navigation Bar (Not full-width).
 * Centers a floating capsule dock above the system navigation bar; the active destination
 * expands smoothly into a wide primary pill showing both icon and title, while inactive
 * destinations render as compact circular icon pills.
 */
@Composable
fun <T> M3EFloatingExpandableNavBar(
    items: List<M3EFloatingNavItem<T>>,
    selectedRoute: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme

    Surface(
        color = scheme.surfaceContainer,
        shape = RoundedCornerShape(36.dp),
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.28f)),
        modifier = modifier.testTag("m3e_floating_nav_bar")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
        ) {
            items.forEach { item ->
                val isSelected = item.route == selectedRoute
                val interactionSource = remember { MutableInteractionSource() }
                val pressed by interactionSource.collectIsPressedAsState()

                val corner by animateDpAsState(
                    targetValue = when {
                        pressed -> 14.dp
                        else -> 24.dp
                    },
                    animationSpec = M3EMotion.spatialDpFast,
                    label = "m3e_nav_pill_corner"
                )
                val scale by animateFloatAsState(
                    targetValue = if (pressed) 0.93f else 1f,
                    animationSpec = M3EMotion.spatialFloatFast,
                    label = "m3e_nav_pill_scale"
                )
                val pillBg by animateColorAsState(
                    targetValue = if (isSelected) scheme.primary else Color.Transparent,
                    animationSpec = M3EMotion.fastEffects(),
                    label = "m3e_nav_pill_bg"
                )
                val pillFg by animateColorAsState(
                    targetValue = if (isSelected) scheme.onPrimary else scheme.onSurfaceVariant,
                    animationSpec = M3EMotion.fastEffects(),
                    label = "m3e_nav_pill_fg"
                )
                val horizontalPad by animateDpAsState(
                    targetValue = if (isSelected) 18.dp else 13.dp,
                    animationSpec = M3EMotion.defaultSpatial(),
                    label = "m3e_nav_pill_hpad"
                )
                val shape = RoundedCornerShape(corner)

                Surface(
                    color = pillBg,
                    contentColor = pillFg,
                    shape = shape,
                    modifier = Modifier
                        .height(48.dp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(shape)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(color = pillFg),
                            onClick = { onSelect(item.route) }
                        )
                        .then(
                            if (item.testTag != null) Modifier.testTag(item.testTag) else Modifier
                        )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = horizontalPad)
                    ) {
                        Icon(
                            imageVector = if (isSelected) item.selectedIcon else item.unselectedIcon,
                            contentDescription = item.label,
                            tint = pillFg,
                            modifier = Modifier.size(21.dp)
                        )
                        AnimatedVisibility(
                            visible = isSelected,
                            enter = androidx.compose.animation.expandHorizontally(
                                animationSpec = M3EMotion.defaultSpatial(),
                                expandFrom = Alignment.Start
                            ) + fadeIn(animationSpec = M3EMotion.fastEffects()),
                            exit = androidx.compose.animation.shrinkHorizontally(
                                animationSpec = M3EMotion.fastSpatial(),
                                shrinkTowards = Alignment.Start
                            ) + fadeOut(animationSpec = M3EMotion.fastEffects())
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = item.label,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.15).sp,
                                    color = pillFg,
                                    maxLines = 1,
                                    softWrap = false,
                                    fontFamily = JakartaFontFamily
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

