package com.hollow.mount.isolation.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset

/**
 * Material 3 Expressive (M3E) Spring-Driven Screen Transitions.
 * Replaces rigid duration curves with natural 120Hz spring physics while
 * respecting OS Reduced Motion preferences when enabled.
 */
object Motion {
    private val spatialSlideSpec = spring<IntOffset>(
        dampingRatio = 0.84f,
        stiffness = 420f
    )
    private val spatialScaleSpec = spring<Float>(
        dampingRatio = 0.78f,
        stiffness = 380f
    )
    private val effectsFadeInSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 700f
    )
    private val effectsFadeOutSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 1100f
    )

    // Push/pop inside a flow (expressive spring shared-axis X)
    fun sharedAxisEnter(forward: Boolean, reducedMotion: Boolean = false): EnterTransition =
        if (reducedMotion) {
            fadeIn(snap())
        } else {
            slideInHorizontally(spatialSlideSpec) { w -> if (forward) w / 5 else -w / 5 } +
                fadeIn(effectsFadeInSpec) +
                scaleIn(initialScale = 0.97f, animationSpec = spatialScaleSpec)
        }

    fun sharedAxisExit(forward: Boolean, reducedMotion: Boolean = false): ExitTransition =
        if (reducedMotion) {
            fadeOut(snap())
        } else {
            slideOutHorizontally(spatialSlideSpec) { w -> if (forward) -w / 6 else w / 6 } +
                fadeOut(effectsFadeOutSpec) +
                scaleOut(targetScale = 0.97f, animationSpec = spatialScaleSpec)
        }

    // Fade-through (expressive spring scale 0.94 -> 1.0)
    fun fadeThroughEnter(reducedMotion: Boolean = false): EnterTransition =
        if (reducedMotion) {
            fadeIn(snap())
        } else {
            fadeIn(effectsFadeInSpec) +
                scaleIn(initialScale = 0.94f, animationSpec = spatialScaleSpec)
        }

    fun fadeThroughExit(reducedMotion: Boolean = false): ExitTransition =
        if (reducedMotion) {
            fadeOut(snap())
        } else {
            fadeOut(effectsFadeOutSpec) +
                scaleOut(targetScale = 0.96f, animationSpec = spatialScaleSpec)
        }

    // Tab peer switch
    fun tabEnter(forward: Boolean, reducedMotion: Boolean = false): EnterTransition =
        if (reducedMotion) {
            fadeIn(snap())
        } else {
            slideInHorizontally(spatialSlideSpec) { w -> if (forward) w / 3 else -w / 3 } +
                fadeIn(effectsFadeInSpec)
        }

    fun tabExit(forward: Boolean, reducedMotion: Boolean = false): ExitTransition =
        if (reducedMotion) {
            fadeOut(snap())
        } else {
            slideOutHorizontally(spatialSlideSpec) { w -> if (forward) -w / 3 else w / 3 } +
                fadeOut(effectsFadeOutSpec)
        }

    // Preview / viewer (expressive spring bloom)
    fun previewEnter(reducedMotion: Boolean = false): EnterTransition =
        if (reducedMotion) {
            fadeIn(snap())
        } else {
            fadeIn(effectsFadeInSpec) +
                scaleIn(initialScale = 0.88f, animationSpec = spatialScaleSpec)
        }

    fun previewExit(reducedMotion: Boolean = false): ExitTransition =
        if (reducedMotion) {
            fadeOut(snap())
        } else {
            fadeOut(effectsFadeOutSpec) +
                scaleOut(targetScale = 0.92f, animationSpec = spatialScaleSpec)
        }
}
