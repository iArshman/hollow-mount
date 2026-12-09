package com.hollow.mount.ui.m3e

import android.animation.ValueAnimator
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset

/**
 * Returns true when the user has enabled Reduced Motion / Animator Duration Scale = 0
 * in Android Developer Options or Accessibility Settings.
 */
@Composable
fun rememberReducedMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val scale = try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        } catch (_: Throwable) {
            1f
        }
        val animatorsEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                ValueAnimator.areAnimatorsEnabled()
            } catch (_: Throwable) {
                true
            }
        } else {
            true
        }
        scale == 0f || !animatorsEnabled
    }
}

/**
 * Material 3 Expressive (M3E) Spring Motion Physics System.
 *
 * Uses natural, physics-driven springs:
 * - Spatial springs have subtle playful bounce (dampingRatio < 1f) for position, size, scale, and shape morphing.
 * - Effects springs are critically damped (dampingRatio = 1f) for color, alpha, and tonal state transitions.
 */
object M3EMotion {
    fun <T> maybeReduced(spec: FiniteAnimationSpec<T>, reducedMotion: Boolean): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spec

    // Spatial springs (shape morphing, press scale, layout movement)
    fun <T> fastSpatial(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(
            dampingRatio = 0.62f,
            stiffness = 800f
        )

    fun <T> defaultSpatial(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(
            dampingRatio = 0.76f,
            stiffness = 380f
        )

    fun <T> slowSpatial(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(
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
    fun <T> fastEffects(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 1400f
        )

    fun <T> defaultEffects(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 800f
        )
}
