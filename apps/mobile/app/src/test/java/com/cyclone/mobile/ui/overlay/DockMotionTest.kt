package com.cyclone.mobile.ui.overlay

import com.cyclone.mobile.ui.overlay.cy.POCKET_MS
import com.cyclone.mobile.ui.overlay.cy.PocketLane
import com.cyclone.mobile.ui.overlay.cy.PocketTicket
import com.cyclone.mobile.ui.overlay.water.WaterRoute
import org.junit.Assert.*
import org.junit.Test

class DockMotionTest {
    private val lane = PocketLane("task", "session", 0, 3, null, null, "run", 22)

    @Test fun noWavesOnAColdEntryOrWhileAnotherInteractionOwnsThePhone() {
        for (route in WaterRoute.values()) {
            for (n in 0 until 128) {
                val yes = { bit: Int -> (n and (1 shl bit)) != 0 }
                val accepted = DockMotion.canStart(
                    route, lensReady = yes(0), cy = yes(1), enabled = yes(2), still = yes(3),
                    holding = yes(4), paused = yes(5), voiceQuiet = yes(6),
                )
                assertEquals(route == WaterRoute.OWNED && n == 0b1000111, accepted)
            }
        }
    }

    @Test fun recognitionIsBriefAndNeverStartsAgainAfterAnObstruction() {
        for (hz in listOf(24, 30, 60, 90, 120, 144)) {
            val cue = PocketTicket(1000, 1, lane)
            var painted = 0
            repeat(hz) { frame ->
                val delta = frame * 1000L / hz
                if (cue.permits(1000L + delta, 1, lane, true)) {
                    assertTrue(delta < POCKET_MS)
                    painted++
                }
            }
            assertTrue(painted in 1 until hz / 2)
            assertFalse(cue.permits(1000, 1, lane, true))
        }
        for (blocked in 0..3) {
            val cue = PocketTicket(1000, 1, lane)
            assertTrue(cue.permits(1010, 1, lane, true))
            val okay = cue.permits(
                if (blocked == 0) 999 else 1020,
                if (blocked == 1) 3 else 1,
                if (blocked == 2) lane.copy(display = 1) else lane,
                blocked != 3,
            )
            assertFalse(okay)
            assertFalse(cue.permits(1030, 1, lane, true))
        }
    }

    @Test fun oneNodNoOvershootDriftOrNonFiniteReplay() {
        for (t in listOf(-1f, 0f, 1f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(0f, DockMotion.dip(t), 0f)
        }
        val frames = (0..1000).map { DockMotion.dip(it / 1000f) }
        assertEquals(1f, frames.max(), .001f)
        assertEquals(-.28f, frames.min(), .001f)
        assertTrue(frames.take(440).all { it >= 0f })
        assertTrue(frames.drop(441).all { it <= 0f })
        assertTrue(frames.zipWithNext().all { (a,b) -> kotlin.math.abs(a - b) < .009f })
    }
}
