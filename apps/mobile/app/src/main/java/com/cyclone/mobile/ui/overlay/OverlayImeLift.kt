package com.cyclone.mobile.ui.overlay

import androidx.compose.runtime.compositionLocalOf

/**
 * Overlay windows do not resize with the IME the way activities do. Gravity.BOTTOM + y is the
 * lift: rest above the nav bar, then ride 8dp above the keyboard once it reaches the composer.
 */
internal object OverlayImeLift {
    const val KEYBOARD_GAP_DP = 8

    /** How long the Ask bar takes to glide to its new height when the keyboard opens or closes (the keyboard's own). */
    const val GLIDE_MS = 280L

    // A docked keyboard ends above Android's own strip. That strip's height is not always told to an overlay window (0 on some
    // phones), and the bar then stayed behind the keyboard: any strip Android has fits in this share of the screen.
    private const val STRIP_SHARE = .08f

    /** The buttons of a question begin below this share of it (measured: at half of it). */
    private const val WORDS_SHARE = .45f

    /** Only docked IME windows can occlude the full bottom composer; floating IMEs do not lift it. */
    fun dockedHeight(screenWidth: Int, screenBottom: Int, left: Int, top: Int, right: Int,
        bottom: Int, navigationBottom: Int): Int =
        if (right - left >= screenWidth * .8f && bottom >= screenBottom - maxOf(navigationBottom + 2, (screenBottom * STRIP_SHARE).toInt()) &&
            top in 1 until screenBottom) (screenBottom - top).coerceAtLeast(0) else 0

    fun resolvedHeight(insetHeight: Int, dockedHeight: Int): Int = maxOf(0, insetHeight, dockedHeight)


    fun windowY(
        followKeyboard: Boolean,
        specBottomMarginPx: Int,
        imeBottomPx: Int,
        navigationBottomPx: Int,
        restGapPx: Int,
        keyboardGapPx: Int,
    ): Int {
        if (!followKeyboard) return specBottomMarginPx.coerceAtLeast(0)
        val rest = (navigationBottomPx + restGapPx).coerceAtLeast(0)
        val keyed = (imeBottomPx + keyboardGapPx).coerceAtLeast(0)
        return maxOf(rest, keyed)
    }

    /**
     * Android's own question ([top] to [bottom] on the screen) lies under the card: the card goes above it, so that every button of
     * the question is free. With too little room above it goes to the top edge and may lie over the first words of the question,
     * which the card itself names, but never as low as its buttons. A card that is taller still stays where it was.
     */
    fun clearOf(restY: Int, cardHeight: Int, screenHeight: Int, top: Int, bottom: Int, gapPx: Int, statusPx: Int): Int {
        val cardTop = screenHeight - restY - cardHeight
        if (cardHeight <= 0 || cardTop >= bottom || screenHeight - restY <= top) return restY
        val above = screenHeight - top + gapPx
        val highest = screenHeight - statusPx - cardHeight
        return if (above <= highest) above else highest.takeIf { screenHeight - it <= top + (bottom - top) * WORDS_SHARE } ?: restY
    }
}

internal val LocalOverlayImeBottomPx = compositionLocalOf { 0 }
