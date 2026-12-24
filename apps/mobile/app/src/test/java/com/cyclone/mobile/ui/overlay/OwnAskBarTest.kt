package com.cyclone.mobile.ui.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnAskBarTest {
    private val idle = OverlayChromeSnapshot()
    private val small = idle.copy(state = OverlayChromeState.ANALYSIS, minimized = true)
    private fun away(s: OverlayChromeSnapshot, task: Boolean = false, card: Boolean = false, own: Boolean = true) =
        OwnAskBar.replaces(s, task, card, own)

    @Test fun theFloatingBarStepsAsideOnlyWhereCycloneHasItsOwn() {
        assertTrue(away(idle)); assertTrue(away(small))
        assertTrue("a finished task that was put away", away(idle.copy(state = OverlayChromeState.DONE, minimized = true)))
        assertFalse("another app is in front", away(small, own = false))
    }

    @Test fun nothingTheOwnerNeedsDisappears() {
        assertFalse("a running task", away(small, task = true))
        assertFalse("a secret, a check-in or background glass", away(small, card = true))
        assertFalse("a draft", away(small.copy(composerText = "buy milk")))
        assertFalse(away(small.copy(voiceListening = true))); assertFalse(away(small.copy(userPaused = true)))
        assertFalse("a question before something is sent", away(small.copy(gateClass = OverlayGateClass.SEND)))
        for (state in listOf(OverlayChromeState.ANALYSIS, OverlayChromeState.WORKING, OverlayChromeState.LIVE, OverlayChromeState.GATE, OverlayChromeState.DONE))
            assertFalse("$state, opened by the owner", away(idle.copy(state = state)))
    }
}
