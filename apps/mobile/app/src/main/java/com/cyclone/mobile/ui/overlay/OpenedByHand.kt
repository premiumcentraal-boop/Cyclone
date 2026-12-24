package com.cyclone.mobile.ui.overlay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The owner opened the Ask bar over a working card. It holds for that run only.
 *
 * One object for as long as the overlay lives, on purpose. It used to be a new state per run, and the card kept the way to
 * the first one: two references to the same local function are equal to Kotlin, whatever they hold, so Compose saw no
 * change and a press on the card opened the bar of a run that was over. Nothing happened, eleven presses in a row.
 */
internal class OpenedByHand {
    /** What is on the card now, set on every composition; another run starts closed. */
    var run: List<Any?> = emptyList()
        set(value) { if (value != field) { field = value; isOpen = false } }
    var isOpen by mutableStateOf(false)
        private set

    fun open() { isOpen = true }
    fun close() { isOpen = false }
}
