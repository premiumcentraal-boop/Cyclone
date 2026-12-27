package com.cyclone.mobile.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnterKeyTest {
    private var steps = 0
    private var slept = 0L
    private fun ask(told: () -> EnterKey.Told?) = EnterKey.searches("shop", told, { steps++; it() }, { slept += it })

    /** The Pixel run of 27 December 2026: the box opened with an old search in it, and Cyclone's own bar had the keyboard. */
    @Test fun cycloneStepsBackToHearWhatTheAppCallsTheKey() {
        assertTrue(ask { if (steps == 0) null else if (slept < 120) EnterKey.Told("cyclone", false) else EnterKey.Told("shop", true) })
        assertEquals(1, steps)
        assertEquals(120L, slept)
    }

    @Test fun anAppThatHasTheKeyboardIsHeardAtOnce() {
        assertTrue(ask { EnterKey.Told("shop", true) })
        assertFalse("Send, Go, Done and Next still ask the owner", ask { EnterKey.Told("shop", false) })
        assertEquals(0, steps); assertEquals(0L, slept)
    }

    @Test fun silenceAndAnotherAppsKeyAreNoSearch() {
        assertFalse(ask { null })
        assertEquals(EnterKey.WAIT_MS, slept)
        assertFalse("somebody else's search key", ask { EnterKey.Told("notes", true) })
        assertFalse("it was only clear afterwards that it sends", ask { if (slept < EnterKey.WAIT_MS * 2 + 80) null else EnterKey.Told("shop", false) })
    }
}
