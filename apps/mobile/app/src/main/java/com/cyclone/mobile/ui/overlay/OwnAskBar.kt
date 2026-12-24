package com.cyclone.mobile.ui.overlay

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * One Ask bar at a time. Cyclone's own pages have one, or the AI tab one touch away; the floating bar lay over their tab bar.
 * While those pages are on the screen and nothing is going on, the floating bar steps aside. A task, a question, a card or a
 * draft brings it back at once: those have no other place.
 */
internal object OwnAskBar {
    private val pages = java.util.concurrent.atomic.AtomicInteger()
    val onScreen: Boolean get() = pages.get() > 0

    fun shown(here: Boolean) {
        val before = onScreen
        if (here) pages.incrementAndGet() else pages.updateAndGet { (it - 1).coerceAtLeast(0) }
        if (before != onScreen) OverlayChromeRuntime.refreshExternalSurface()
    }

    fun replaces(floating: OverlayChromeSnapshot, taskActive: Boolean, card: Boolean, ownBar: Boolean = onScreen): Boolean =
        ownBar && !taskActive && !card && !floating.voiceListening && !floating.userPaused && floating.composerText.isBlank() &&
            floating.gateClass == null && (floating.state == OverlayChromeState.IDLE || floating.minimized || floating.launcherCollapsed)

    /** Say it where the tab bar is drawn; it counts only while Cyclone itself is in front. */
    @Composable
    fun Here() {
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            var counted = false
            fun set(here: Boolean) { if (counted != here) { counted = here; shown(here) } }
            val watch = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) set(true) else if (event == Lifecycle.Event.ON_PAUSE) set(false)
            }
            owner.lifecycle.addObserver(watch)
            onDispose { owner.lifecycle.removeObserver(watch); set(false) }
        }
    }
}
