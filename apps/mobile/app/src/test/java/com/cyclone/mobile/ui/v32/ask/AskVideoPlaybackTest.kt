package com.cyclone.mobile.ui.v32.ask

import com.cyclone.mobile.ui.v32.ask.AskVideoPlayback.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AskVideoPlaybackTest {
    @Test fun resumeBeforePrepareAndPauseBeforeCallbackNeverStartAPausedPlayer() {
        val gate = AskVideoPlayback(still = false)
        assertNull(gate.visible(true))
        assertNull(gate.visible(false))
        assertNull(gate.ready())
        assertEquals(Action.START, gate.visible(true))
        assertNull(gate.visible(true))
        assertNull(gate.ready())
        assertEquals(Action.PAUSE, gate.visible(false))
        assertNull(gate.visible(false))
        assertEquals(Action.START, gate.visible(true))
    }

    @Test fun aNewSurfaceNeedsFreshPreparationButKeepsVisibility() {
        val gate = AskVideoPlayback(still = false)
        assertNull(gate.ready())
        assertEquals(Action.START, gate.visible(true))
        gate.detached()
        assertNull(gate.visible(false))
        assertNull(gate.visible(true))
        assertEquals(Action.START, gate.ready())
    }

    @Test fun reducedMotionSeeksOncePerSurfaceAndNeverPlays() {
        val gate = AskVideoPlayback(still = true)
        assertNull(gate.visible(true))
        assertEquals(Action.SHOW_STILL, gate.ready())
        assertNull(gate.visible(false))
        assertNull(gate.visible(true))
        assertNull(gate.ready())
        gate.detached()
        assertEquals(Action.SHOW_STILL, gate.ready())
    }
}
