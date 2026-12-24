package com.cyclone.mobile.ui.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenedByHandTest {
    private fun way(to: OpenedByHand): () -> Unit {
        fun openComposer() = to.open()
        return ::openComposer
    }

    /** Why there is one object and not one per run: to Kotlin, and so to Compose, these two are the same. */
    @Test fun twoWaysToDifferentRunsLookEqual() {
        assertEquals(way(OpenedByHand()), way(OpenedByHand()))
    }

    @Test fun anOldWayStillOpensTheRunThatIsOnTheCard() {
        val bar = OpenedByHand()
        bar.run = listOf(null, "", false)
        val kept = way(bar)
        bar.run = listOf("mission-1", "mission-1", true)
        assertFalse(bar.isOpen)
        kept()
        assertTrue(bar.isOpen)
        // The same run composed again keeps it; closing it, or another run, does not.
        bar.run = listOf("mission-1", "mission-1", true)
        assertTrue(bar.isOpen)
        bar.run = listOf("mission-2", "mission-2", true)
        assertFalse(bar.isOpen)
        kept(); bar.close()
        assertFalse(bar.isOpen)
    }
}
