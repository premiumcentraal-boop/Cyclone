package com.cyclone.mobile.ui.overlay

import org.junit.Assert.*
import org.junit.Test

class DockHoldCueTest {
    @Test fun noPaintOnTapsAndNoFrameCanArmTheStopAction() {
        val start = 100L
        val cue = DockHoldCue()
        assertFalse(cue.sample(DockHoldCue.NONE, start))
        cue.begin(start)
        for (dt in 0L..DockHoldCue.LEAD_MS) {
            assertTrue(cue.sample(start, start+dt))
            assertEquals(0f, cue.fraction, 0f)
        }
        for (dt in DockHoldCue.LEAD_MS+1 until SidePress.HOLD_MS) {
            val previous = cue.fraction
            assertTrue(cue.sample(start, start+dt))
            assertTrue(cue.fraction > previous && cue.fraction < 1f)
        }
        assertFalse(cue.sample(start, start + SidePress.HOLD_MS))
        assertEquals(0f, cue.fraction, 0f)
        // The recognizer alone decides on release, not the number of frames a GPU got to draw.
        assertEquals(SideRelease.TAP, SidePress(start).release(start + SidePress.HOLD_MS - 1))
        assertEquals(SideRelease.STOP, SidePress(start).release(start + SidePress.HOLD_MS))
    }

    @Test fun cancelledFramesCannotRestartOrChangeANewerGesture() {
        val cue = DockHoldCue()
        cue.begin(0)
        assertTrue(cue.sample(0, 800))
        cue.clear()
        assertFalse(cue.sample(0, 810))
        assertEquals(0f, cue.fraction, 0f)
        cue.begin(900)
        assertTrue(cue.sample(900, 1200))
        val latest = cue.fraction
        assertTrue(latest > 0f)
        assertFalse(cue.sample(0, 1351))
        assertEquals(latest, cue.fraction, 0f)
        assertEquals(900, cue.down)
        assertFalse(cue.sample(900, 899))
        assertEquals(DockHoldCue.NONE, cue.down)
        cue.begin(-2)
        assertEquals(DockHoldCue.NONE, cue.down)
    }

    @Test fun chargeAlwaysEndsWithoutRestartsEvenWhenTheDisplaySkipsFrames() {
        for (fps in listOf(10,24,30,60,90,120,144)) {
            val cue = DockHoldCue()
            val press = SidePress(800)
            cue.begin(800)
            for (i in 0..(2*fps)) {
                val dt = 1000L*i/fps
                val active = cue.sample(800, 800+dt)
                assertEquals(dt < SidePress.HOLD_MS, active)
                assertEquals(dt in DockHoldCue.LEAD_MS+1 until SidePress.HOLD_MS, cue.fraction > 0f)
            }
            assertEquals(DockHoldCue.NONE, cue.down)
            press.cancel()
            assertEquals(SideRelease.NONE, press.release(2800))
        }
    }
}
