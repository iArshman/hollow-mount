package com.hollow.mount.ui.m3e

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset

/**
 * Material 3 Expressive (M3E) Spring Motion Physics System.
 *
 * Uses natural, physics-driven springs:
 * - Spatial springs have subtle playful bounce (dampingRatio < 1f) for position, size, scale, and shape morphing.
 * - Effects springs are critically damped (dampingRatio = 1f) for color, alpha, and tonal state transitions.
 */
object M3EMotion {
    // Spatial springs (shape morphing, press scale, layout movement)
    fun <T> fastSpatial(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.62f,
        stiffness = 800f
    )

    fun <T> defaultSpatial(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.76f,
        stiffness = 380f
    )

    fun <T> slowSpatial(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.80f,
        stiffness = 200f
    )

    val spatialDpFast: FiniteAnimationSpec<Dp> = spring(
        dampingRatio = 0.62f,
        stiffness = 800f
    )

    val spatialFloatFast: FiniteAnimationSpec<Float> = spring(
        dampingRatio = 0.60f,
        stiffness = 850f
    )

    val spatialOffsetDefault: FiniteAnimationSpec<IntOffset> = spring(
        dampingRatio = 0.82f,
        stiffness = 420f
    )

    // Effects springs (colors, alpha, selection fills — zero overshoot)
    fun <T> fastEffects(): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 1400f
    )

    fun <T> defaultEffects(): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 800f
    )
}
