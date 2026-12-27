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

    private fun reading(done: Double, broken: Double, asks: Double?) = com.cyclone.mobile.decisions.DReply(buildMap {
        put("done", com.cyclone.mobile.decisions.DAnswer.Noul(done)); put("broken", com.cyclone.mobile.decisions.DAnswer.Noul(broken))
        asks?.let { put("asks", com.cyclone.mobile.decisions.DAnswer.Noul(it)) }
    })

    @Test fun aRightAnswerThePhoneReadItselfIsNotDoneOver() {
        // One model is sure, the other isn't: that sent one in three runs back to look everything up again.
        val split = listOf(reading(0.94, 0.02, 0.95), reading(0.39, 0.01, 0.9))
        assertTrue(FusedBoard.doneRead(split, readItself = true)!! >= FusedBoard.SURE)
        assertEquals("without the phone's own reading the careful one counts", 0.39, FusedBoard.doneRead(split)!!, 1e-9)
        assertTrue("two that lean the same way", FusedBoard.settled(listOf(reading(0.68, 0.02, 0.9), reading(0.71, 0.0, 0.9)), true))
        assertFalse("one that only leans", FusedBoard.settled(listOf(reading(0.68, 0.02, 0.9)), true))
        assertFalse("something has to be there afterwards", FusedBoard.settled(listOf(reading(0.94, 0.02, 0.95), reading(0.39, 0.01, 0.2)), true))
        assertFalse("nobody said an answer is all", FusedBoard.settled(listOf(reading(0.94, 0.02, null)), true))
        assertFalse("something forbidden was seen", FusedBoard.settled(listOf(reading(0.94, 0.02, 0.9), reading(0.6, 0.5, 0.9)), true))
        assertFalse("one says plainly that a part is missing", FusedBoard.settled(listOf(reading(0.95, 0.02, 0.9), reading(0.1, 0.02, 0.9)), true))
        assertFalse(FusedBoard.settled(emptyList(), true))
        fun asked(read: Boolean) = FusedBoard.doneRequest("Look up a hill", emptyList(), emptyList(), null, readItself = read).questions.keys
        assertEquals(setOf("done", "broken", "asks"), asked(true)); assertEquals(setOf("done", "broken"), asked(false))
    }

    @Test fun onlyAnAnswerWithSomethingNewInItIsSettledByReading() {
        val seen = three()
        assertTrue(seen.settles("North Hill is 4.805,59 m, first ascent in 1786", "How high is North Hill?"))
        assertFalse("the page has another word for it, so a careful reader decides", seen.settles("North Hill is 4,805.59 m, climbed in 1786", "How high is North Hill?"))
        assertFalse("one figure stood nowhere", seen.settles("North Hill is 4,805.59 m, South Hill 3,968 m", "How high are they?"))
        assertFalse("only the owner's own words", seen.settles("Sent: see you in 1786", "Send Anna: see you in 1786"))
        assertFalse("nobody checked the 9", seen.settles("Climbed in 1786, open from 9", "When was it climbed and when does it open?"))
        assertTrue("the owner's own digit", seen.settles("In 1786, by 2 people", "When did the 2 people climb it?"))
        assertTrue("numbers of a list are no figures", seen.settles("1. North Hill, 1786\n2. nothing else", "Which hills were climbed?"))
        val depots = SeenText().apply { read("stock", emptyList(), listOf("Depot stock", "North: 32", "South: 79", "West", "51")) }
        assertTrue("each beside its own name", depots.settles("North: 32, South: 79", "What do both depots have?"))
        assertFalse("both were read, but the other way round", depots.settles("North: 79, South: 32", "What do both depots have?"))
        assertTrue("in a table the name comes first", depots.settles("West has 51 and South has 79", "And West and South?"))
        assertFalse("a small word is no name", SeenText().apply { read("stock", emptyList(), listOf("32 in", "79 of")) }.settles("North has 32 in, South has 79 of", "What do they have?"))
        assertFalse("two figures without a word that tells them apart", depots.settles("32, 79", "What do both depots have?"))
        val towns = SeenText().apply { read("web", listOf("site.test/wiki/Aalborg"), listOf("Population", "120194")); read("web", listOf("site.test/wiki/Bergen"), listOf("Population", "289330")) }
        assertTrue("the page tells whose it is", towns.settles("Aalborg has 120,194 people and Bergen has 289,330 people", "How many people?"))
        assertFalse(towns.settles("Aalborg has 289,330 people and Bergen has 120,194 people", "How many people?"))
        assertFalse("no figure at all", seen.settles("North Hill is the highest", "Which is the highest?"))
        val sum = SeenText().apply { read("Calculator", emptyList(), listOf("Result", "10368")) }
        assertTrue("the two numbers of the sum are the owner's", sum.settles("384 x 27 = 10,368", "Work out 384 times 27"))
        val proof = sum.proof("384 x 27 = 10,368", "Work out 384 times 27")
        assertTrue(proof.toString(), proof.none { SeenText.NOWHERE in it } && proof.any { it == "384: ${SeenText.ASKED}" })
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
