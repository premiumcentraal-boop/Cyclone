package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.NewFileCount
import com.cyclone.mobile.decisions.DPart
import com.cyclone.mobile.runtime.background.DoingNow
import com.cyclone.mobile.ui.overlay.OverlayGlassCopy
import com.cyclone.mobile.ui.v32.CycloneTaskVisualState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Driver 9.6: a hard count of new files, a card that says what is being done, and an honest word for "done, not proved". */
class Driver96Test {
    @Test fun oneFileOnThreeShelvesIsOneFile() {
        val c = NewFileCount()
        assertEquals(0, c.count())
        assertTrue("zero is said, with its limit", NewFileCount.line(0).contains(": 0 (an app"))
        c.notice(listOf(2127), inserted = true, deleted = false)   // Downloads
        c.notice(listOf(2127), inserted = true, deleted = false)   // Images
        c.notice(listOf(2127), inserted = false, deleted = false)  // an update of the same file
        c.notice(listOf(90), inserted = false, deleted = false)    // an old file that was only touched
        assertEquals(1, c.count())
        assertTrue(NewFileCount.line(c.count()).endsWith(": 1"))
        c.notice(listOf(2128), inserted = true, deleted = false)
        c.notice(listOf(2127), inserted = false, deleted = true)
        assertEquals("a file that went away again is not counted", 1, c.count())
    }

    @Test fun theFinalCheckIsToldThatTheCountDecides() {
        val r = FusedBoard.doneRequest("Save exactly one photo", emptyList(), emptyList(), null, listOf("Tapped \"Download\"", "The phone's own count of new files (photos, videos, sound, downloads) since the task began: 1"))
        assertTrue(r.state.filterIsInstance<DPart.Text>().any { "since the task began: 1" in it.text })
        assertTrue("own count of new files" in r.questions.getValue("broken").toString())
        assertTrue("a copy that was already there" in r.questions.getValue("done").toString())
    }

    @Test fun theCardNamesTheActionAndNeverWhatWasTypedOrShown() {
        assertEquals("Opening Chrome", DoingNow.line("open_app", "{\"app\":\"Chrome\"}"))
        assertEquals("Opening the app", DoingNow.line("open_app", "{\"app\":\"com.example.bank\"}"))
        assertEquals("Opening the app", DoingNow.line("open_app", "broken"))
        assertEquals("Typing", DoingNow.line("type_text", "{\"text\":\"my secret words\"}"))
        assertNull("a note is nothing to see", DoingNow.line("note", "{}"))
        listOf("tap", "tap_point", "swipe", "scroll", "type_text", "task_finish", "screen_look").forEach { tool ->
            assertFalse(DoingNow.line(tool, "{\"text\":\"hidden\",\"ref\":\"e1\"}")!!.contains("hidden"))
        }
    }

    @Test fun workThatWasDoneButNotProvedAsksForALook() {
        val failed = CycloneTaskVisualState.FAILED
        assertEquals("Please check", OverlayGlassCopy.chip(failed, "Couldn't confirm: please check. Saved one photo."))
        assertEquals("Couldn't finish", OverlayGlassCopy.chip(failed, "Couldn't finish: stuck on a page."))
        assertEquals("Couldn't finish", OverlayGlassCopy.chip(failed, null))
        assertEquals("Done", OverlayGlassCopy.chip(CycloneTaskVisualState.DONE, "Couldn't confirm"))
    }
}
