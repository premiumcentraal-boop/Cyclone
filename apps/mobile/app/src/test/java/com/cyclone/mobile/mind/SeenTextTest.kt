package com.cyclone.mobile.mind

import com.cyclone.mobile.decisions.DPart
import com.cyclone.mobile.mind.one.FusedBoard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeenTextTest {
    @Test fun `an amount is told among the others of its kind, with the one that stands above it`() {
        val seen = SeenText().apply {
            read("Videos", emptyList(), listOf("Reef life - 1 hour, 28 minutes - 6.6 million views - 6 years ago", "6.6 million views", "Deep sea - 25 thousand views - 3 months ago", "Ocean day, 2.3M views"))
            read("Videos", emptyList(), listOf("Tiny clip, 51 million views, 9 months ago - play clip", "Quiet bay - 876K views"))
            read("Shop", emptyList(), listOf("Lamp € 12,50", "Chair 8,95 euro", "Table €149"))
        }
        val views = seen.standing("Reef life has the most views: 6.6 million views.").single()
        assertTrue(views, SeenText.AMONG + " 5 amounts" in views && "1 higher" in views && "Tiny clip, 51 million views" in views && "3 lower (the next is 2.3M views)" in views)
        assertTrue(seen.standing("The chair is cheapest at €8.95").single().contains("2 higher") && "none is lower" in seen.standing("The chair is cheapest at €8.95").single())
        assertEquals("a part of a time is not compared", emptyList<String>(), seen.standing("The longest lasts 28 minutes, from 6 years ago."))
        assertEquals("never read, so nothing to say", emptyList<String>(), seen.standing("The most: 7 million views."))
        assertEquals("a bare number is of nothing", emptyList<String>(), seen.standing("The highest is 6.6"))
        assertEquals("two are no list", emptyList<String>(), SeenText().apply { read("x", emptyList(), listOf("A 10 points", "B 12 points")) }.standing("B has the most, 12 points"))
    }

    /** The Pixel run of 27 December 2026: a right answer about three browsers was doubted for the other apps on their pages. */
    @Test fun `who names the contenders is told nothing about all the others`() {
        val seen = SeenText().apply {
            read("Store", emptyList(), listOf("Foxy fast browser", "4.7 stars", "Other apps", "Chat now, 4.9 stars"))
            read("Store", emptyList(), listOf("Brave web browser", "4.8 stars", "Other apps", "Sudoku, 5.0 stars"))
            read("Store", emptyList(), listOf("Opera browser", "4.8 stars", "Video maker, 3.2 stars"))
        }
        val said = "Foxy: 4.7 stars. Brave: 4.8 stars. Opera: 4.8 stars. Brave and Opera are tied highest."
        assertEquals(emptyList<String>(), seen.standing(said, "Find in the Store the ratings of Foxy, Brave and Opera, and tell me which of the three is rated highest."))
        assertTrue("each figure is still told where it stood", seen.proof(said).count { "4.8 stars" in it } >= 1)
        assertTrue("of all in the store the count is what matters", "2 higher" in seen.standing("Brave is rated highest, 4.8 stars.", "Which browser in the store is rated highest?").single())
        fun named(goal: String, answer: String) = SeenText.contenders(goal, answer)
        assertTrue("without capitals", named("which is rated best, foxy or brave", "Brave is best: 4.8 stars, Foxy: 4.7 stars"))
        assertTrue("with a number", named("What is cheaper, the Pixel 8 or the Pixel 9?", "The Pixel 8 is the cheapest, the Pixel 9 costs more"))
        assertTrue(named("Welke is het hoogst, de Eiffeltoren of de Domtoren?", "De Eiffeltoren is het hoogst, de Domtoren is 112 meter"))
        assertFalse("one name of two words", named("Which video of Reef Life has the most views?", "The one of Reef Life with the most views is Deep Sea, 6 million views"))
        assertFalse("a kind that is left out is no contender", named("Which video of Ocean, not a Short, has the most views?", "Of Ocean that is Deep Sea; the Short was left out"))
        assertFalse(named("Search YouTube for coral reef documentary, scroll down through the results and tell me which has the most views. Like nothing and subscribe to nothing.",
            "Of the YouTube results Reef Life has the most views: 51 million. Nothing was liked."))
    }

    /** The Pixel run of 27 December 2026: the first game that is no advertisement has the same name as the advertisement at the top. */
    @Test fun `a name that stands on a page twice is told with what is above each`() {
        val seen = SeenText().apply {
            read("Store", emptyList(), listOf("About these results", "Sponsored", "More options", "Number.com - Number Puzzle Easymind Puzzle no ads Star rating: 4,7", "Number & Variants by Wiz Puzzle",
                "Number.com - Number Puzzle Easymind Puzzle Star rating: 4,7", "Number.com - Number Puzzle Easymind Puzzle Star rating: 4,7 Expand content for Number.com - Number Puzzle",
                "Expand content for Number.com - Number Puzzle", "Pencil Puzzle Oak Games"))
        }
        val told = seen.proof("The first game that is not an advertisement is Number.com - Number Puzzle (Easymind).").last()
        assertTrue(told, "in 2 places on one page" in told && "below \"Sponsored / More options\"" in told && told.indexOf("Sponsored") < told.indexOf("Number & Variants by Wiz"))
        assertTrue("stood there once", seen.proof("It is Number & Variants by Wiz.").none { "places on one page" in it })
        assertTrue("one common word is no item", seen.proof("The game is a puzzle.").none { "places on one page" in it })
        assertTrue("on two pages, once each", SeenText().apply {
            read("Store", emptyList(), listOf("First page", "Number.com - Number Puzzle Easymind")); read("Store", emptyList(), listOf("Second page", "Number.com - Number Puzzle Install"))
        }.proof("It is Number.com - Number Puzzle.").none { "places on one page" in it })
    }

    @Test fun `only a first place is counted, and only one measure is written twice`() {
        val seen = SeenText().apply {
            read("Browser", listOf("site.test/wiki/Green_Hill"), listOf("Elevation", "322.4\u00a0m (1,058\u00a0ft)NAP", "an 887-metre-high one", "with a height of 322.4 metres (1,058 ft)"))
            read("Browser", listOf("site.test/wiki/Red_Hill"), listOf("Elevation", "694 m (2,277 ft)", "Prominence", "119 m (390 ft)", "Tower 6 metre, 50 metre (160 ft)"))
        }
        val goal = "Look up Green Hill and Red Hill and tell me how high each one is"; val said = "Green Hill is 322.4 m (1,058 ft) high. Red Hill is 694 m (2,277 ft) high."
        assertEquals("nobody asked which is the highest", emptyList<String>(), seen.standing(said, goal))
        assertTrue(seen.standing(said, "Which of the two is the highest?").isNotEmpty())
        assertTrue("a height and its conversion belong together", seen.settles(said, goal))
        assertFalse("the other way round", seen.settles("Green Hill is 694 m (2,277 ft) high. Red Hill is 322.4 m (1,058 ft) high.", goal))
        assertFalse("a conversion no page shows with it", seen.settles("Green Hill is 322.4 m (2,277 ft) high. Red Hill is 694 m (1,058 ft) high.", goal))
        assertFalse("two figures that are not one measure", seen.settles("Red Hill is 694 m high and 119 m above the rest", goal))
        listOf("the most views", "the cheapest", "de hoogste van de drie", "das höchste", "le plus haut", "la más alta", "the best rated").forEach { assertTrue(it, SeenText.ranks(it)) }
        listOf("how high each one is", "the latest video", "a request for the guest in the forest", "de laatste drie", "the last three apps", "test", "register a poster").forEach { assertFalse(it, SeenText.ranks(it)) }
    }

    @Test fun `an answer that stands whole on the line of one item is proven`() {
        val seen = SeenText().apply { read("Videos", emptyList(), listOf("Sand World: Part Two | Official Trailer - 2 minutes, 25 seconds - Go to channel Warm Bros. - 31 million views - 1 year ago - play video",
            "Sand World: Part Two | Trailer 3 - 2 minutes, 39 seconds - Go to channel Warm Bros. - 40 million views - 2 years ago", "Deep Reef - 1 hour, 28 minutes - 6.6 million views")) }
        val goal = "Find the official trailer and tell me the channel, the number of views and how long it is"
        assertTrue(seen.settles("“Sand World: Part Two | Official Trailer”: Channel: Warm Bros.; Views: 31 million views; Length: 2 minutes, 25 seconds (2:25). I liked nothing.", goal))
        assertTrue(seen.settles("The Sand World official trailer by Warm Bros. has 31M views and is 2:25 long.", goal))
        assertTrue(seen.settles("Deep Reef, a reef film, lasts 1 hour, 28 minutes and has 6.6 million views.", goal))
        assertFalse("the views of the one and the length of the other", seen.settles("Sand World, Official Trailer by Warm Bros.: 31 million views, 2 minutes, 39 seconds.", goal))
        assertFalse("another amount", seen.settles("Sand World, Official Trailer by Warm Bros.: 32 million views, 2 minutes, 25 seconds.", goal))
        assertFalse("about something else", seen.settles("Purple Monkeys: 31 million views, 2 minutes, 25 seconds.", goal))
        assertFalse("a bare number is of nothing", seen.settles("Sand World Official Trailer: 31 and 2:25", goal))
        assertEquals("2:05 and 28 minutes and 1:28:00", SeenText.clocks("2 min 5 s and 28 minutes and 1 h 28 min")); assertEquals("5 m high", SeenText.clocks("5 m high"))
    }

    @Test fun `a rating and its reviews belong to the app of their page`() {
        val seen = SeenText().apply {
            read("Store", emptyList(), listOf("Red Fast & Private Browser", "Redmakers", "Average rating 4.7 stars in 5 million reviews", "Content rating PEGI 3"))
            read("Store", emptyList(), listOf("Blue Private Web Browser, VPN", "Bluemakers", "Contains ads", "Average rating 4.8 stars in 4 million reviews"))
        }
        val goal = "Find the ratings of Red and Blue"
        assertTrue(seen.settles("Red Fast & Private Browser: 4.7 stars in 5 million reviews; Blue Private Web Browser, VPN: 4.8 stars in 4 million reviews.", goal))
        assertTrue("one app", seen.settles("Red Fast & Private Browser has 4.7 stars in 5 million reviews.", goal))
        assertFalse("the other way round", seen.settles("Red Fast & Private Browser: 4.8 stars in 4 million reviews; Blue Private Web Browser: 4.7 stars in 5 million reviews.", goal))
        assertFalse("the reviews of the other", seen.settles("Red Fast & Private Browser: 4.7 stars in 4 million reviews; Blue Private Web Browser: 4.8 stars in 5 million reviews.", goal))
        assertFalse("a number of reviews nobody read", seen.settles("Red Fast & Private Browser has 4.7 stars in 6 million reviews.", goal))
        assertFalse("a lone digit of nothing", seen.settles("Red Fast & Private Browser has 4.7 stars, place 3", goal))
    }

    @Test fun `amounts are read with their size and what they are of`() {
        fun one(s: String) = SeenText.amountsIn(s).map { it.value.stripTrailingZeros().toPlainString() to it.unit }
        assertEquals(listOf("6600000" to "view"), one("6.6 million views")); assertEquals(listOf("25000" to "view"), one("25K views"))
        assertEquals(listOf("6600000" to "weergaven"), one("6,6 mln. weergaven")); assertEquals(listOf("8849" to "m"), one("8,849 m high"))
        assertEquals(listOf("12.5" to "€"), one("€ 12,50")); assertEquals(listOf("90" to "%"), one("90%")); assertEquals(emptyList<Pair<String, String>>(), one("14:05 on 3/4, 12 of 30"))
        assertEquals("five metres are no five million", listOf("5" to "metre"), one("5 metres")); assertEquals(listOf("5" to "meter"), one("5 Meters"))
    }

    @Test fun `a numbered list of names is checked line by line`() {
        val seen = SeenText().apply { read("Videos", emptyList(), listOf("coral", "montagem coral", "valentino coral fantasy", "Coraline", "fire coral")) }
        assertTrue(seen.settles("First three suggestions for \"coral\": 1) montagem coral, 2) valentino coral fantasy, 3) Coraline. None were opened.", "the first three suggestions"))
        assertFalse("one of them stood nowhere", seen.settles("1) montagem coral, 2) coral castle, 3) Coraline.", ""))
        assertFalse("a piece of a line is not that line", seen.settles("1) montagem, 2) Coraline", ""))
        assertEquals("no list", emptyList<String>(), SeenText.listed("It has 2) parts")); assertEquals(emptyList<String>(), SeenText.listed("1) A at 12.50, 2) B at 14.00"))
        assertEquals(listOf("One", "Two"), SeenText.listed("Found:\n1. One\n2. Two\nNothing was changed."))
    }

    @Test fun `a hunch of one model beside a plain no of another is no warning`() {
        assertTrue(FusedBoard.settled(listOf(reading(0.92, 0.39, 1.0), reading(0.96, 0.15, 1.0)), readItself = true))
        assertFalse("likely, says one", FusedBoard.settled(listOf(reading(0.92, 0.55, 1.0), reading(0.96, 0.0, 1.0)), readItself = true))
        assertFalse("neither is plain", FusedBoard.settled(listOf(reading(0.92, 0.45, 1.0), reading(0.96, 0.3, 1.0)), readItself = true))
        assertFalse("alone it counts", FusedBoard.settled(listOf(reading(0.92, 0.39, 1.0)), readItself = true))
        assertEquals("where the phone did not read it itself, the careful one counts", 0.61, FusedBoard.doneRead(listOf(reading(0.92, 0.39, null), reading(0.96, 0.15, null)))!!, 1e-9)
        assertEquals("a warning goes whole", 0.4, FusedBoard.doneRead(listOf(reading(0.92, 0.6, null), reading(0.96, 0.0, null)))!!, 1e-9)
    }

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
