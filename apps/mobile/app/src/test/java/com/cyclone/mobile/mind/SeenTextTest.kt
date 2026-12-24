package com.cyclone.mobile.mind

import com.cyclone.mobile.decisions.DPart
import com.cyclone.mobile.mind.one.FusedBoard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeenTextTest {
    private fun three() = SeenText().apply {
        read("Browser", listOf("site.test/wiki/North_Hill"), listOf("North Hill", "The hill is 4,805.59 m high.", "Elevation", "4,805.59 m (15,766.4 ft)"))
        read("Browser", listOf(""), listOf("First ascent", "8 August 1786 by two climbers"))
        read("Browser", listOf("https://www.site.test/wiki/South_Hill"), listOf("Elevation", "3,967 m", "First ascent", "11 August 1858", "Restored", "1786"))
    }

    @Test fun whatWasReadOnEarlierPagesIsProvenAtTheEnd() {
        val said = three().proof("The results: North Hill is 4,805.59 m, first ascent 8 August 1786. South Hill is 3,967 m, first ascent in 1858.")
        fun of(what: String) = said.single { it.startsWith("$what: ") }
        assertTrue(of("4,805.59"), "Browser, site.test/wiki/North_Hill" in of("4,805.59"))
        assertTrue("the address holds while the page scrolls, and the fitting place is named", "North_Hill" in of("1786") && "First ascent / 8 August 1786" in of("1786"))
        assertTrue(of("3,967"), "South_Hill" in of("3,967") && "Elevation / 3,967 m" in of("3,967"))
        assertTrue(said.any { it.startsWith("South Hill: Browser") })
        assertFalse(said.any { SeenText.NOWHERE in it })
    }

    @Test fun aFigureNobodyReadIsSaidToo() {
        val said = three().proof("It is 4,810 m high.")
        assertEquals(listOf("4,810: ${SeenText.NOWHERE}"), said)
        assertEquals("nothing to check", emptyList<String>(), three().proof("It is done."))
        assertEquals("a part of a longer number is not that number", listOf("967: ${SeenText.NOWHERE}"), three().proof("It is 967 m."))
    }

    @Test fun oneFigureOfTwoThingsIsShownForBoth() {
        val seen = SeenText().apply {
            read("Store", emptyList(), listOf("Red Browser", "Average rating 4.8 stars"))
            read("Store", emptyList(), listOf("Blue Browser", "Star rating: 4,8"))
        }
        val said = seen.proof("Red and Blue Browser are both rated 4.8.").first { it.startsWith("4.8") }
        assertTrue(said, "Red Browser" in said && "Blue Browser" in said)
    }

    @Test fun theSameFiguresToldAgainAreTheSameAnswer() {
        assertTrue(SeenText.sameFigures("A is 4.7, B is 4.8", "Highest: B with 4,8; A has 4.7."))
        assertFalse(SeenText.sameFigures("A is 4.7", "A is 4.7, B is 4.8"))
        assertFalse("words alone say nothing", SeenText.sameFigures("Saved the note", "Saved the note"))
    }

    @Test fun aDoubtAboutTooMuchNeverSendsCycloneThroughTheOwnersThings() {
        assertTrue("don't search through the owner's own things" in FusedBoard.afterDoubt(FusedBoard.OVERDONE))
        assertTrue("If something is missing, do that" in FusedBoard.afterDoubt("It isn't clear that everything asked for is there"))
        assertTrue("If something is missing, do that" in FusedBoard.afterDoubt(null))
        assertTrue("an extra empty tab" in FusedBoard.doneRequest("x", emptyList(), emptyList(), null).questions.getValue("broken").toString())
    }

    @Test fun oneFigureHasManySpellings() {
        listOf("4,805.59", "4.805,59", "4805.59", "4805,59").forEach { assertEquals(it, "4805.59", SeenText.plain(it)) }
        listOf("10,368", "10.368", "10\u202f368", "10368").forEach { assertEquals(it, "10368", SeenText.plain(it)) }
        assertEquals("1234567", SeenText.plain("1,234,567")); assertEquals("4.7", SeenText.plain("4,7")); assertEquals("14:05", SeenText.plain("14:05"))
    }

    @Test fun theFinalCheckGetsThePhonesOwnReading() {
        val with = FusedBoard.doneRequest("Look up two hills", emptyList(), emptyList(), null, listOf("Opened a page"), "North Hill is 4,805.59 m.",
            proof = three().proof("North Hill is 4,805.59 m."))
        val text = with.state.filterIsInstance<DPart.Text>().joinToString("\n") { it.text }
        assertTrue(text, "Checked by the phone itself" in text && "North_Hill" in text)
        assertTrue("an earlier page counts", "that page need not be open any more" in with.questions.getValue("done").toString())
        val without = FusedBoard.doneRequest("Look up two hills", emptyList(), emptyList(), null, listOf("Opened a page"), "Done.")
        assertFalse("need not be open" in without.questions.getValue("done").toString())
    }
}
