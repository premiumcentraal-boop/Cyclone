package com.cyclone.mobile.ui.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OverlayGesturePassthroughTest {
    @Before
    fun reset() {
        OverlayGesturePassthrough.resetForTests()
    }

    @Test
    fun hostPassthroughIsOffUntilAStrokeRuns() {
        assertFalse(OverlayGesturePassthrough.active())
    }

    @Test
    fun acquireAppliesTrueAndReleaseAppliesFalse() {
        val events = mutableListOf<Boolean>()
        OverlayGesturePassthrough.bind { events += it }
        val result = OverlayGesturePassthrough.withHostPassthrough {
            assertTrue(OverlayGesturePassthrough.active())
            7
        }
        assertEquals(7, result)
        assertFalse(OverlayGesturePassthrough.active())
        assertEquals(listOf(true, false), events)
    }

    @Test
    fun nestedStrokesDoNotRestoreUntilTheOuterStrokeFinishes() {
        val events = mutableListOf<Boolean>()
        OverlayGesturePassthrough.bind { events += it }
        OverlayGesturePassthrough.withHostPassthrough {
            OverlayGesturePassthrough.withHostPassthrough {
                assertTrue(OverlayGesturePassthrough.active())
            }
            assertTrue(OverlayGesturePassthrough.active())
        }
        assertFalse(OverlayGesturePassthrough.active())
        assertEquals(listOf(true, false), events)
    }

    @Test
    fun aStrokeThatOnlyReachedCyclonesOwnLayerIsPlayedOnceMore() {
        OverlayGesturePassthrough.regions { listOf(intArrayOf(0, 1800, 1080, 2300)) }
        val onGlass = floatArrayOf(300f, 2000f, 300f, 2000f)
        var played = 0
        val missedOnce = OverlayGesturePassthrough.withOneStroke(onGlass, pause = {}) { if (++played == 1) OverlayGesturePassthrough.stray(301f, 1999f); played }
        assertEquals(2, missedOnce)
        assertFalse("the second one arrived", OverlayGesturePassthrough.consumeStrayed())
        played = 0
        OverlayGesturePassthrough.withOneStroke(onGlass, pause = {}) { played++; OverlayGesturePassthrough.stray(300f, 2000f) }
        assertEquals("never a third time", 2, played)
        assertTrue("and that is told", OverlayGesturePassthrough.consumeStrayed())
        played = 0
        OverlayGesturePassthrough.withOneStroke(onGlass, pause = {}) { played++; OverlayGesturePassthrough.stray(900f, 2200f) }
        assertEquals("the owner's own finger elsewhere on the bar repeats nothing", 1, played)
        played = 0
        OverlayGesturePassthrough.withOneStroke(onGlass, pause = {}) { played++ }
        assertEquals("a stroke that arrived is never repeated", 1, played)
        played = 0
        OverlayGesturePassthrough.withOneStroke(floatArrayOf(300f, 900f, 300f, 900f), pause = { error("no waiting beside the glass") }) { played++ }
        assertEquals(1, played)
    }

    @Test
    fun cycloneWaitsWhileTheOwnersFingerIsOnItsBar() {
        OverlayGesturePassthrough.regions { listOf(intArrayOf(0, 1800, 1080, 2300)) }
        OverlayGesturePassthrough.ownerTouches = true
        var looks = 0
        OverlayGesturePassthrough.withOneStroke(floatArrayOf(300f, 900f, 300f, 900f), pause = { looks++ }) { }
        assertEquals("beside the bar nothing waits", 0, looks)
        OverlayGesturePassthrough.withOneStroke(floatArrayOf(300f, 2000f, 300f, 2000f), pause = { if (++looks == 5) OverlayGesturePassthrough.ownerTouches = false }) {
            assertFalse("the finger is up before Cyclone taps there", OverlayGesturePassthrough.ownerTouches)
        }
        OverlayGesturePassthrough.ownerTouches = true
        var played = 0
        OverlayGesturePassthrough.withOneStroke(floatArrayOf(300f, 2000f, 300f, 2000f), pause = {}) { played++ }
        assertEquals("never for ever", 1, played)
    }

    @Test
    fun exceptionStillReleasesPassthrough() {
        OverlayGesturePassthrough.bind { }
        try {
            OverlayGesturePassthrough.withHostPassthrough<Unit> {
                error("stroke failed")
            }
        } catch (_: IllegalStateException) {
        }
        assertFalse(OverlayGesturePassthrough.active())
    }

    @Test
    fun aTouchDuringOrJustAfterCyclonesOwnGestureIsNeverTheOwners() {
        assertFalse("nothing injected yet", OverlayGesturePassthrough.injectedRecently())
        OverlayGesturePassthrough.bind { }
        OverlayGesturePassthrough.withHostPassthrough {
            assertTrue(OverlayGesturePassthrough.injectedRecently())
        }
        val now = System.nanoTime() / 1_000_000
        assertTrue("the echo of the gesture", OverlayGesturePassthrough.injectedRecently(nowMs = now))
        assertFalse("the owner, a moment later", OverlayGesturePassthrough.injectedRecently(nowMs = now + OverlayGesturePassthrough.INJECTED_ECHO_MS + 50))
    }
}
