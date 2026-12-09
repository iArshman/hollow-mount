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
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hollow.mount.ui.theme.JakartaFontFamily
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Dynamic bottom clearance below scrollable screens when the floating bottom dock is active. */
val LocalBottomDockClearance = compositionLocalOf { 88.dp }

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
 */
@Composable
fun rememberM3EGroupedShape(
    position: M3EGroupPosition,
    pressed: Boolean = false,
    outerRadius: Dp = 22.dp,
    innerRadius: Dp = 6.dp,
    pressedRadius: Dp = 14.dp
): Shape {
    val reducedMotion = rememberReducedMotionEnabled()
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
    val top by animateDpAsState(
        targetValue = topTarget,
        animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialDpFast, reducedMotion),
        label = "m3e_top_corner"
    )
    val bottom by animateDpAsState(
        targetValue = bottomTarget,
        animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialDpFast, reducedMotion),
        label = "m3e_bottom_corner"
    )
    return RoundedCornerShape(
        topStart = top,
        topEnd = top,
        bottomStart = bottom,
        bottomEnd = bottom
    )
}

/**
 * Material 3 Expressive tactile connected container card with focus ring, pointer affordance,
 * and reduced-motion-safe spring press-scale & corner morphing.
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
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotionEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val shape = rememberM3EGroupedShape(
        position = position,
        pressed = pressed && onClick != null && !reducedMotion,
        outerRadius = outerRadius,
        innerRadius = innerRadius
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null && !reducedMotion) 0.985f else 1f,
        animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialFloatFast, reducedMotion),
        label = "m3e_card_scale"
    )
    val animatedBg by animateColorAsState(
        targetValue = containerColor,
        animationSpec = M3EMotion.fastEffects(reducedMotion),
        label = "m3e_card_bg"
    )
    val effectiveBorder = when {
        focused && onClick != null -> BorderStroke(1.75.dp, scheme.primary)
        borderColor != null -> BorderStroke(0.75.dp, borderColor)
        else -> null
    }

    Surface(
        color = animatedBg,
        shape = shape,
        border = effectiveBorder,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .then(
                if (onClick != null) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(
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
 * Material 3 Expressive Button — enforces >= 48dp touch height, keyboard focus border,
 * hand pointer affordance, and spring morph physics.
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
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotionEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val corner by animateDpAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 11.dp else 24.dp,
        animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialDpFast, reducedMotion),
        label = "m3e_btn_corner"
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.96f else 1f,
        animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialFloatFast, reducedMotion),
        label = "m3e_btn_scale"
    )
    val shape = RoundedCornerShape(corner)
    val bg by animateColorAsState(
        targetValue = if (enabled) containerColor else containerColor.copy(alpha = 0.38f),
        animationSpec = M3EMotion.fastEffects(reducedMotion),
        label = "m3e_btn_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (enabled) contentColor else contentColor.copy(alpha = 0.65f),
        animationSpec = M3EMotion.fastEffects(reducedMotion),
        label = "m3e_btn_fg"
    )

    Surface(
        color = bg,
        contentColor = fg,
        shape = shape,
        border = if (focused && enabled) BorderStroke(2.dp, scheme.primary) else null,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(
                enabled = enabled,
                role = Role.Button,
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
 * Material 3 Expressive Tonal Icon Button — enforces >= 48dp accessible hit target,
 * focus border, and hand pointer icon.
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
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotionEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val corner by animateDpAsState(
        targetValue = if (pressed && !reducedMotion) 12.dp else size / 2,
        animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialDpFast, reducedMotion),
        label = "m3e_icon_btn_corner"
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.92f else 1f,
        animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialFloatFast, reducedMotion),
        label = "m3e_icon_btn_scale"
    )
    val shape = RoundedCornerShape(corner)
    val touchSize = maxOf(size, 48.dp)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = touchSize, minHeight = touchSize)
            .clip(CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                role = Role.Button,
                interactionSource = interactionSource,
                indication = ripple(bounded = false, radius = touchSize / 2),
                onClick = onClick
            )
    ) {
        Surface(
            color = containerColor,
            contentColor = contentColor,
            shape = shape,
            border = if (focused) BorderStroke(1.5.dp, scheme.primary) else null,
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
 * Material 3 Expressive Connected Button Group with Tab semantics and font-scaling resilience.
 */
@Composable
fun <T> M3EConnectedButtonGroup(
    items: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotionEnabled()
    val isDense = items.size >= 5
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        items.forEachIndexed { index, (value, label) ->
            val isSelected = value == selected
            val interactionSource = remember { MutableInteractionSource() }
            val pressed by interactionSource.collectIsPressedAsState()
            val focused by interactionSource.collectIsFocusedAsState()

            val startCornerTarget = when {
                isSelected -> 20.dp
                pressed && !reducedMotion -> 14.dp
                index == 0 -> 20.dp
                else -> 6.dp
            }
            val endCornerTarget = when {
                isSelected -> 20.dp
                pressed && !reducedMotion -> 14.dp
                index == items.lastIndex -> 20.dp
                else -> 6.dp
            }
            val startCorner by animateDpAsState(
                targetValue = startCornerTarget,
                animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialDpFast, reducedMotion),
                label = "seg_start"
            )
            val endCorner by animateDpAsState(
                targetValue = endCornerTarget,
                animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialDpFast, reducedMotion),
                label = "seg_end"
            )
            val bg by animateColorAsState(
                targetValue = if (isSelected) scheme.primary else scheme.surfaceContainerHigh,
                animationSpec = M3EMotion.fastEffects(reducedMotion),
                label = "seg_bg"
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) scheme.onPrimary else scheme.onSurfaceVariant,
                animationSpec = M3EMotion.fastEffects(reducedMotion),
                label = "seg_fg"
            )
            val scale by animateFloatAsState(
                targetValue = if (pressed && !reducedMotion) 0.96f else 1f,
                animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialFloatFast, reducedMotion),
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
                border = if (focused) BorderStroke(1.5.dp, scheme.primary) else null,
                modifier = Modifier
                    .weight(if (isSelected) baseWeight * 1.06f else baseWeight)
                    .heightIn(min = 48.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(shape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .semantics {
                        this.selected = isSelected
                        this.role = Role.Tab
                    }
                    .clickable(
                        interactionSource = interactionSource,
                        indication = ripple(),
                        onClick = { onSelect(value) }
                    )
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = if (isDense) 4.dp else 6.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = label,
                        fontSize = if (isDense) 12.sp else 13.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = JakartaFontFamily
                    )
                }
            }
        }
    }
}

/**
 * Material 3 Expressive Full-Pill Search Bar with KeyboardOptions/IME action & text-scaling safe height.
 */
@Composable
fun M3ESearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Search,
    onSearch: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotionEnabled()
    Surface(
        color = scheme.surfaceContainerHigh,
        shape = RoundedCornerShape(25.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .padding(start = 16.dp, end = 6.dp)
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
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 10.dp)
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
                    keyboardOptions = KeyboardOptions(imeAction = imeAction),
                    keyboardActions = KeyboardActions(
                        onSearch = { onSearch?.invoke() },
                        onDone = { onSearch?.invoke() }
                    ),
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
                enter = if (reducedMotion) fadeIn(snap()) else fadeIn(M3EMotion.fastEffects()) + scaleIn(M3EMotion.fastSpatial()),
                exit = if (reducedMotion) fadeOut(snap()) else fadeOut(M3EMotion.fastEffects()) + scaleOut(M3EMotion.fastSpatial())
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .pointerHoverIcon(PointerIcon.Hand)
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
                            contentDescription = "Clear search",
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
 * Material 3 Expressive Top App Bar — standardized height, clean status-bar insets, zero double headers.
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
 * Signature Material 3 Expressive Section Header with accessibility heading semantics.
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
                fontFamily = JakartaFontFamily,
                modifier = Modifier.semantics { heading() }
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
 * Signature Material 3 Expressive Morphing Polygon Loading Indicator (respects Reduced Motion).
 */
@Composable
fun M3ELoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    contained: Boolean = true,
    color: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val rotation: Float
    val morphPhase: Float
    if (reducedMotion) {
        rotation = 0f
        morphPhase = 0.5f
    } else {
        val transition = rememberInfiniteTransition(label = "m3e_loader")
        val animRot by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "m3e_loader_rot"
        )
        val animMorph by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1300, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "m3e_loader_morph"
        )
        rotation = animRot
        morphPhase = animMorph
    }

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
 * Calm tonal skeleton list placeholder for improved loading perception.
 */
@Composable
fun M3ESkeletonList(
    count: Int = 6,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotionEnabled()
    val pulseAlpha: Float
    if (reducedMotion) {
        pulseAlpha = 0.65f
    } else {
        val transition = rememberInfiniteTransition(label = "m3e_skeleton")
        val anim by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "m3e_skeleton_alpha"
        )
        pulseAlpha = anim
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        repeat(count) { idx ->
            val pos = m3eGroupPosition(idx, count)
            val topR = if (pos == M3EGroupPosition.SINGLE || pos == M3EGroupPosition.TOP) 22.dp else 6.dp
            val botR = if (pos == M3EGroupPosition.SINGLE || pos == M3EGroupPosition.BOTTOM) 22.dp else 6.dp
            Surface(
                color = scheme.surface,
                shape = RoundedCornerShape(topStart = topR, topEnd = topR, bottomStart = botR, bottomEnd = botR),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .alpha(pulseAlpha)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(scheme.surfaceContainerHigh)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .height(14.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(scheme.surfaceContainerHigh)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.35f)
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(scheme.surfaceContainer)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Material 3 Expressive Extended FAB — soft 20dp squircle with >= 52dp hit target and pointer icon.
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
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotionEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val corner by animateDpAsState(
        targetValue = if (pressed && !reducedMotion) 13.dp else 20.dp,
        animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialDpFast, reducedMotion),
        label = "m3e_fab_corner"
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.94f else 1f,
        animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialFloatFast, reducedMotion),
        label = "m3e_fab_scale"
    )
    val shape = RoundedCornerShape(corner)

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = shape,
        shadowElevation = 4.dp,
        tonalElevation = 3.dp,
        border = if (focused) BorderStroke(2.dp, scheme.primary) else null,
        modifier = modifier
            .defaultMinSize(minHeight = 52.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                role = Role.Button,
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)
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
 * Item model for the Material 3 Expressive Floating Expandable Navigation Bar & Adaptive Rail.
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
 * TalkBack announces each tab cleanly without duplicate label readouts (`Role.Tab`, single label).
 */
@Composable
fun <T> M3EFloatingExpandableNavBar(
    items: List<M3EFloatingNavItem<T>>,
    selectedRoute: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotionEnabled()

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
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 7.dp)
        ) {
            items.forEach { item ->
                val isSelected = item.route == selectedRoute
                val interactionSource = remember { MutableInteractionSource() }
                val pressed by interactionSource.collectIsPressedAsState()
                val focused by interactionSource.collectIsFocusedAsState()

                val corner by animateDpAsState(
                    targetValue = if (pressed && !reducedMotion) 14.dp else 24.dp,
                    animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialDpFast, reducedMotion),
                    label = "m3e_nav_pill_corner"
                )
                val scale by animateFloatAsState(
                    targetValue = if (pressed && !reducedMotion) 0.93f else 1f,
                    animationSpec = M3EMotion.maybeReduced(M3EMotion.spatialFloatFast, reducedMotion),
                    label = "m3e_nav_pill_scale"
                )
                val pillBg by animateColorAsState(
                    targetValue = if (isSelected) scheme.primary else Color.Transparent,
                    animationSpec = M3EMotion.fastEffects(reducedMotion),
                    label = "m3e_nav_pill_bg"
                )
                val pillFg by animateColorAsState(
                    targetValue = if (isSelected) scheme.onPrimary else scheme.onSurfaceVariant,
                    animationSpec = M3EMotion.fastEffects(reducedMotion),
                    label = "m3e_nav_pill_fg"
                )
                val horizontalPad by animateDpAsState(
                    targetValue = if (isSelected) 16.dp else 13.dp,
                    animationSpec = M3EMotion.defaultSpatial(reducedMotion),
                    label = "m3e_nav_pill_hpad"
                )
                val shape = RoundedCornerShape(corner)

                Surface(
                    color = pillBg,
                    contentColor = pillFg,
                    shape = shape,
                    border = if (focused) BorderStroke(1.5.dp, scheme.primary) else null,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .height(48.dp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(shape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .semantics {
                            this.selected = isSelected
                            this.role = Role.Tab
                        }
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
                            // Avoid double TalkBack announcement when expanded label is visible
                            contentDescription = if (isSelected) null else item.label,
                            tint = pillFg,
                            modifier = Modifier.size(21.dp)
                        )
                        AnimatedVisibility(
                            visible = isSelected,
                            enter = if (reducedMotion) fadeIn(snap()) else expandHorizontally(
                                animationSpec = M3EMotion.defaultSpatial(),
                                expandFrom = Alignment.Start
                            ) + fadeIn(animationSpec = M3EMotion.fastEffects()),
                            exit = if (reducedMotion) fadeOut(snap()) else shrinkHorizontally(
                                animationSpec = M3EMotion.fastSpatial(),
                                shrinkTowards = Alignment.Start
                            ) + fadeOut(animationSpec = M3EMotion.fastEffects())
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(modifier = Modifier.width(7.dp))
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
