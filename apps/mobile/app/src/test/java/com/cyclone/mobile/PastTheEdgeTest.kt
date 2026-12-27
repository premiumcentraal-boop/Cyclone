package com.cyclone.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The boxes are the ones two versions of the browser really reported for a long page. */
class PastTheEdgeTest {
    private fun real(bounds: UiBounds, vararg said: Pair<String, Int>) = PastTheEdge.real(bounds) { said.toMap()[it] }

    @Test fun aLineThatWentByIsGoneInTheOlderBrowser() {
        // Only the clipped edge is told; the other one in the box is genuine.
        val above = UiBounds(0, 275, 1084, -1447)
        val flat = UiBounds(0, 275, 1084, 275)
        assertTrue(PastTheEdge.gone(flat, real(flat, PastTheEdge.TOP to -1600, PastTheEdge.BOTTOM to -1447)))
        assertEquals(-1600, real(above, PastTheEdge.TOP to -1600)!!.top)
        assertEquals(-1447, real(above, PastTheEdge.TOP to -1600)!!.bottom)
    }

    @Test fun aWrapperWithoutHeightIsReadThrough() {
        val flat = UiBounds(0, 400, 1080, 400)
        assertFalse(PastTheEdge.gone(flat, real(flat, PastTheEdge.TOP to 400, PastTheEdge.BOTTOM to 400, PastTheEdge.LEFT to 0, PastTheEdge.RIGHT to 1080)))
    }

    @Test fun anOrdinaryAppSaysNothingSoNothingIsLeftOut() {
        val flat = UiBounds(0, 400, 1080, 400)
        assertNull(real(flat))
        assertFalse(PastTheEdge.gone(flat, null))
    }

    @Test fun whatIsPartlyInSightStays() {
        val cut = UiBounds(0, 275, 1080, 300)
        assertFalse(PastTheEdge.gone(cut, real(cut, PastTheEdge.TOP to 100, PastTheEdge.BOTTOM to 300)))
    }

    @Test fun onlyBlocksOfWordsAreLeftClosed() {
        assertTrue(PastTheEdge.closed("paragraph", 5))
        assertTrue(PastTheEdge.closed("genericContainer", 0))
        // A header can hold a bar that stays on the screen, and a form its other fields.
        for (role in listOf("banner", "genericContainer", "form", "list", null)) assertFalse("$role", PastTheEdge.closed(role, 1))
    }

    @Test fun aHeadingAnswersBeforeALineThatMentionsIt() {
        val wanted = "early life"
        assertEquals(PastTheEdge.EXACT, PastTheEdge.worth("early life", "heading", wanted))
        assertEquals(PastTheEdge.HEADING, PastTheEdge.worth("early life [edit]", "heading", wanted))
        assertTrue("chapter 10 is not chapter 1", PastTheEdge.worth("chapter 10", "heading", "chapter 1") < PastTheEdge.worth("chapter 1", "link", "chapter 1"))
        assertTrue(PastTheEdge.worth("early life", "link", wanted) > PastTheEdge.worth("see early life for more", "paragraph", wanted))
        assertEquals(0, PastTheEdge.worth("later life", "heading", wanted))
        assertEquals("the words in another order", 1, PastTheEdge.worth("life in the early years", "paragraph", wanted))
    }
}
