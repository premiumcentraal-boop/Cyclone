package com.cyclone.mobile.ui.overlay

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.IntSize

/**
 * The one way Cyclone's overlay moves. Opening, folding, the Ask bar becoming the island and back, a card's section
 * unfolding: all ride the same critically damped spring, so every part of the stack starts, travels and lands together
 * (no overshoot, no part arriving before another, no slide from below). Fades use the same spring, so nothing pops.
 * A spring also picks up mid-way from where a motion is when the owner reverses it, instead of jumping.
 */
object OverlayMotion {
    /** Critically damped: the fastest settle with no bounce. */
    const val DAMPING = Spring.DampingRatioNoBouncy
    /**
     * About 230 ms to settle (was about 320 ms at 420): the overlay answers a tap at once and still reads as one
     * gesture. Faster also means fewer frames of window resize while a card grows or folds.
     */
    const val STIFFNESS = 800f

    val float: FiniteAnimationSpec<Float> = spring(DAMPING, STIFFNESS, visibilityThreshold = 0.001f)
    val size: FiniteAnimationSpec<IntSize> = spring(DAMPING, STIFFNESS, visibilityThreshold = IntSize.VisibilityThreshold)
    private val fade: FiniteAnimationSpec<Float> = spring(DAMPING, STIFFNESS)

    /**
     * One surface handing over to another in the same place (Ask bar and island, composer and gate), while the size
     * rides the one spring.
     *
     * Alpha.131: the new surface (drawn on top) fades in first and the old one stays solid until the new one is nearly
     * there, then fades out. So the glass is never see-through mid-swap. The old order (out first, then in) left a
     * near-empty frame the owner saw as a flicker on every tab or mode switch.
     */
    fun swap(): ContentTransform = ContentTransform(
        fadeIn(tween(SWAP_IN_MS)), fadeOut(tween(SWAP_OUT_MS, delayMillis = SWAP_IN_MS - SWAP_OUT_MS / 2)),
        targetContentZIndex = 1f,
        // Alpha.134: in Lite the size snaps, so the overlay's window resizes once instead of on every frame of the
        // swap; the crossfade (drawn, no layout) stays.
        sizeTransform = SizeTransform(clip = false) { _, _ -> if (OverlayLite.active) snap() else size },
    )

    internal const val SWAP_IN_MS = 110
    internal const val SWAP_OUT_MS = 80

    /** A part of a card unfolding below what is already there. Lite fades it in at its full size (no per-frame resize). */
    fun unfold(): EnterTransition = if (OverlayLite.active) fadeIn(fade) else fadeIn(fade) + expandVertically(size, expandFrom = Alignment.Top)

    /** And folding back up. */
    fun fold(): ExitTransition = if (OverlayLite.active) fadeOut(fade) else fadeOut(fade) + shrinkVertically(size, shrinkTowards = Alignment.Top)
}
