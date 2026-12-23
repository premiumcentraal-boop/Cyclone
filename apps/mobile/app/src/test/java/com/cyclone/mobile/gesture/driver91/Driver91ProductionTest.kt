package com.cyclone.mobile.gesture.driver91

import org.junit.Assert.*
import org.junit.Test

class Driver91ProductionTest {
    private val viewport = Driver91Paths.Rect(0, 0, 1080, 2400)
    private val corridor = Driver91Paths.Rect(80, 450, 1000, 1650)

    @Test fun allCardinalDefaultsUseOneCentredBoundedStroke() {
        for (dir in Driver91Paths.Direction.values()) {
            val p = Driver91Paths.plan(Driver91Paths.Cardinal(dir, 180), viewport, corridor, 0)
            assertEquals(Driver91Paths.Shape.CARDINAL, p.shape())
            assertEquals(2, p.vertices().size)
            assertEquals(180L, p.durationMs())
            val (a, b) = p.vertices()
            when (dir) {
                Driver91Paths.Direction.LEFT -> { assertTrue(b.x() < a.x()); assertEquals(a.y(), b.y(), 0.0) }
                Driver91Paths.Direction.RIGHT -> { assertTrue(b.x() > a.x()); assertEquals(a.y(), b.y(), 0.0) }
                Driver91Paths.Direction.UP -> { assertTrue(b.y() < a.y()); assertEquals(a.x(), b.x(), 0.0) }
                Driver91Paths.Direction.DOWN -> { assertTrue(b.y() > a.y()); assertEquals(a.x(), b.x(), 0.0) }
            }
            p.vertices().forEach {
                assertTrue(it.x() > corridor.left() + 8 && it.x() < corridor.right() - 8)
                assertTrue(it.y() > corridor.top() + 8 && it.y() < corridor.bottom() - 8)
            }
        }
    }

    @Test fun shortIsShorterAndDoesNotInventDirectionOrRetarget() {
        val short = Driver91Paths.Cardinal(Driver91Paths.Direction.UP, 120, Driver91Paths.Travel.SHORT)
        val page = Driver91Paths.Cardinal(Driver91Paths.Direction.UP, 120)
        assertTrue(Driver91Paths.plan(short, viewport, corridor, 0).lengthPx() <
            Driver91Paths.plan(page, viewport, corridor, 0).lengthPx())
        assertThrows(IllegalArgumentException::class.java) {
            Driver91Paths.plan(short, viewport, Driver91Paths.Rect(80, 450, 1100, 1650), 0)
        }
        assertThrows(IllegalArgumentException::class.java) { Driver91Paths.plan(short, viewport, corridor, 1) }
        assertThrows(IllegalArgumentException::class.java) {
            Driver91Paths.plan(short, viewport, Driver91Paths.Rect(0, 0, 60, 480), 0)
        }
        assertThrows(IllegalArgumentException::class.java) { Driver91Paths.Cardinal(Driver91Paths.Direction.LEFT, 30) }
        assertThrows(IllegalArgumentException::class.java) { Driver91Paths.Cardinal(Driver91Paths.Direction.LEFT, 2_000) }
    }

    @Test fun uncertainOrRefusedFlightCannotBeReplayed() {
        var checked = 0
        val stopped = Driver91Foreground.OneAttempt()
        assertFalse(stopped.take { checked++; false })
        assertFalse(stopped.take { checked++; true })
        assertEquals(1, checked)
        val active = Driver91Foreground.OneAttempt()
        assertTrue(active.take { checked++; true })
        assertFalse(active.take { checked++; true })
        assertEquals(2, checked)
    }

    @Test fun onlyOrdinaryOwnerScopedTypedSwipesSelectTheNewPath() {
        val gate: (String, Boolean, String, String, String, Boolean, Boolean) -> Boolean =
            Driver91Foreground::eligible
        assertTrue(gate("up", true, "page", "", "", false, false))
        assertTrue(gate("left", true, "peek", "straight-ish", "off", false, false))
        assertFalse(gate("left", false, "page", "", "", false, false))
        assertFalse(gate("left", true, "page", "", "", true, false))
        assertFalse(gate("left", true, "page", "", "", false, true))
        assertFalse(gate("left", true, "page", "arc", "", false, false))
        assertFalse(gate("left", true, "page", "", "normal", false, false))
        assertFalse(gate("down", true, "everything", "", "", false, false))
        assertFalse(gate("other", true, "page", "", "", false, false))
    }

    @Test fun aPageThatKeepsMovingIsTheSamePageAndAnotherWindowIsNot() {
        val seen = com.cyclone.mobile.agent.ObservationSurface("default-foreground", 0, "driver91", "7:1:0:true:true:0,0,1080,2400", 1080, 2400, 0, 41)
        assertTrue(Driver91Foreground.sameWindows(seen.copy(revision = 97), seen))
        assertFalse(Driver91Foreground.sameWindows(seen.copy(windowSignature = "8:1:0:true:true:0,0,1080,2400"), seen))
        assertFalse(Driver91Foreground.sameWindows(seen.copy(rotation = 1), seen))
        assertFalse(Driver91Foreground.sameWindows(seen.copy(width = 2400, height = 1080), seen))
        assertFalse(Driver91Foreground.sameWindows(seen.copy(displayId = 3), seen))
    }
}
