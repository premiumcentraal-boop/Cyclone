package com.cyclone.mobile.gesture

import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollFeelTest {
    private val density = 2.625f
    private val area = GestureBounds(0f, 200f, 1080f, 2300f)
    private val screen = GestureBounds(0f, 0f, 1080f, 2400f)
    private val visible = 2100f

    private fun plan(feel: ScrollFeel, purpose: ScrollPurpose, seed: Long) = ScrollPlanner.plan(feel, purpose, true, area, screen, visible,
        density, Handedness.RIGHT, SeededGestureRng(seed)) { true }

    @After fun clean() = ScrollFeelBook.forget()

    /** Lists that answer quite differently; the hand has to find out by itself. */
    private fun learned(drag: Float, roll: Float, purpose: ScrollPurpose = ScrollPurpose.READ, rounds: Int = 12): List<Float> {
        val list = ScrollFeel(drag, roll)
        var feel = ScrollFeel()
        return (1..rounds).map { round ->
            val planned = plan(feel, purpose, round * 7919L)!!
            val moved = list.expectPx(planned.stroke, density)
            feel = feel.learn(planned.stroke, if (moved > visible) ScrollOutcome.Beyond else ScrollOutcome.Moved(moved), visible, density)
            moved / visible
        }
    }

    @Test fun itLearnsHowAListAnswers() {
        for ((drag, roll) in listOf(1f to 1f, 1f to 0.2f, 0.8f to 1.6f, 1f to 0f)) {
            val shares = learned(drag, roll)
            println("scroll-feel drag=$drag roll=$roll " + shares.joinToString { "%.2f".format(it) })
            shares.drop(5).forEach { assertTrue("drag $drag roll $roll gave $shares", it in 0.5f..0.97f) }
        }
    }

    @Test fun readingNeverPassesOverARowOnceTheListIsKnown() {
        learned(1f, 1f, rounds = 40).drop(4).forEach { assertTrue("$it", it < 1f) }
    }

    @Test fun noTwoScrollsAreTheSame() {
        val feel = ScrollFeel(1f, 1f, 0.05f, 10)
        val plans = (1L..40L).map { plan(feel, ScrollPurpose.READ, it)!! }
        assertEquals(40, plans.map { listOf(it.swipe.start, it.swipe.end, it.swipe.durationMs) }.toSet().size)
        plans.forEach { assertTrue("${it.expectedPx / visible}", it.expectedPx / visible in 0.55f..0.93f) }
    }

    @Test fun thePurposeDecidesHowFar() {
        val feel = ScrollFeel(1f, 1f, 0.05f, 10)
        fun mean(p: ScrollPurpose) = (1L..30L).map { plan(feel, p, it)!!.expectedPx / visible }.average()
        val short = mean(ScrollPurpose.NUDGE); val read = mean(ScrollPurpose.READ); val far = mean(ScrollPurpose.FAR)
        assertTrue("$short $read $far", short < 0.45 && short < read && read < far && far > 1.2)
    }

    @Test fun aStrokeThatMayNotStartThereIsNotPlayed() {
        assertNull(ScrollPlanner.plan(ScrollFeel(), ScrollPurpose.READ, true, area, screen, visible, density, Handedness.RIGHT, SeededGestureRng(1)) { false })
    }

    @Test fun aFeedThatTurnsPagesIsRecognised() {
        var feel = ScrollFeel()
        repeat(3) { feel = feel.learn(ScrollStroke(700f, 0f), ScrollOutcome.Beyond, visible, density) }
        assertTrue(feel.turnsPages)
        assertTrue(plan(feel, ScrollPurpose.READ, 3)!!.stroke.travelPx < visible * 0.75f)
        assertTrue("a page that moves by hand is an ordinary list again", !feel.learn(ScrollStroke(700f, 0f), ScrollOutcome.Moved(690f), visible, density).turnsPages)
    }

    @Test fun aSlowDragThatCameOutRightGivesNoTrustInAFlick() {
        var feel = ScrollFeel()
        repeat(10) { feel = feel.learn(ScrollStroke(1400f, 0f), ScrollOutcome.Moved(1400f), visible, density) }
        assertEquals(ScrollFeel().doubt, feel.doubt, 0.001f)
        val flick = ScrollStroke(900f, 4000f)
        repeat(10) { feel = feel.learn(flick, ScrollOutcome.Moved(feel.expectPx(flick, density)), visible, density) }
        assertTrue("${feel.doubt}", feel.doubt < 0.1f)
    }

    /** A list that rolls out a little further one time than another, as real ones do. */
    @Test fun anUncertainListIsNotOverrun() {
        val rng = SeededGestureRng(77)
        var feel = ScrollFeel(); var beyond = 0
        repeat(200) { round ->
            val planned = plan(feel, ScrollPurpose.READ, round * 104729L)!!
            val moved = ScrollFeel(1f, (0.7 + rng.nextSignedUnit() * 0.5).toFloat()).expectPx(planned.stroke, density)
            if (moved > visible) beyond++
            feel = feel.learn(planned.stroke, if (moved > visible) ScrollOutcome.Beyond else ScrollOutcome.Moved(moved), visible, density)
        }
        println("scroll-uncertain beyond=$beyond of 200, $feel")
        assertTrue("$beyond of 200", beyond <= 6)
    }

    @Test fun standingStillTeachesNothing() {
        val feel = ScrollFeel(0.9f, 0.8f, 0.1f, 5)
        assertEquals(feel, feel.learn(ScrollStroke(900f, 4000f), ScrollOutcome.Still, visible, density))
    }

    @Test fun whatWasLearnedSurvivesBeingWrittenDown() {
        val feel = ScrollFeel(0.9f, 0.8f, 0.1f, 5, 2)
        assertEquals(feel, ScrollFeel.fromJson(feel.toJson()))
    }

    // ---- measuring ----

    private fun row(said: String, top: Int, height: Int = 80) = JSONObject().put("text", said).put("class", "TextView").put("visibleToUser", true)
        .put("bounds", JSONObject().put("left", 40).put("right", 1000).put("top", top).put("bottom", top + height))
    private fun page(vararg rows: JSONObject) = JSONArray(rows.toList())

    private val before = page(row("Title bar", 210), *Array(12) { row("Row $it", 400 + it * 150) })

    @Test fun theSameRowsTellHowFarItWent() {
        val after = page(row("Title bar", 210), *Array(12) { row("Row ${it + 6}", 400 + it * 150) })
        assertEquals(ScrollOutcome.Moved(900f), ScrollSeen.outcome(before, after, 200, 2300))
    }

    @Test fun aTallBlockIsMeasuredByTheEndThatShows() {
        fun block(n: Int, top: Int, bottom: Int) = row("A paragraph as long as a real one, number $n", maxOf(top, 200), minOf(bottom, 2300) - maxOf(top, 200))
        val was = page(*Array(4) { block(it, 200 + it * 900, 1080 + it * 900) })
        val now = page(*Array(5) { block(it, 200 + it * 900 - 1500, 1080 + it * 900 - 1500) }.filter {
            it.getJSONObject("bounds").run { getInt("bottom") > 200 && getInt("top") < 2300 } }.toTypedArray())
        assertEquals(ScrollOutcome.Moved(1500f), ScrollSeen.outcome(was, now, 200, 2300))
    }

    @Test fun aWordThatStandsInTwoPlacesDoesNotDecide() {
        // Another "stone" and another "built": both listed twice in the same spot, as a browser does with a link.
        val was = page(*Array(12) { row("Row $it", 400 + it * 150) }, row("stone", 1900, 40), row("stone", 1900, 40).put("class", "View"))
        val now = page(*Array(12) { row("Row ${it + 40}", 400 + it * 150) }, row("stone", 1500, 40), row("stone", 1500, 40).put("class", "View"))
        assertEquals(ScrollOutcome.Beyond, ScrollSeen.outcome(was, now, 200, 2300))
    }

    @Test fun anUnchangedPageStoodStill() = assertEquals(ScrollOutcome.Still, ScrollSeen.outcome(before, before, 200, 2300))

    @Test fun nothingFamiliarMeansFurtherThanWasInSight() {
        val after = page(row("Title bar", 210), *Array(12) { row("Row ${it + 40}", 400 + it * 150) })
        assertEquals(ScrollOutcome.Beyond, ScrollSeen.outcome(before, after, 200, 2300))
    }

    private fun clip(maker: String, text: String, likes: Int, clock: String = "09:41") = page(row("Browser bar", 60), row("For you", 210), row("Like", 900), row("Comment", 1100),
        row("Share", 1300), row("More", 1500), row("Reels", 2200, 60), row(maker, 1900), row(text, 2000), row("$likes likes", 2100, 60), row(clock, 10))

    @Test fun anotherVideoBetweenTheSameButtonsIsNotTheEnd() {
        assertEquals(ScrollOutcome.Turned, ScrollSeen.outcome(clip("anna", "In the garden", 12), clip("piet", "A quick soup", 40), 200, 2300))
        assertEquals(ScrollOutcome.Still, ScrollSeen.outcome(clip("anna", "In the garden", 12), clip("anna", "In the garden", 12, "09:42"), 200, 2300))
        assertNull("a counter went on", ScrollSeen.outcome(clip("anna", "In the garden", 12), clip("anna", "In the garden", 13), 200, 2300))
    }

    @Test fun afterThreeOthersItTurnsPagesWithAFlick() {
        var feel = ScrollFeel()
        repeat(3) { feel = feel.learn(ScrollStroke(700f, 3000f), ScrollOutcome.Turned, visible, density) }
        assertTrue((1L..30L).all { plan(feel, ScrollPurpose.READ, it)!!.swipe.ending == StrokeEnding.FLICK })
    }

    @Test fun beingStoppedByTheEndTeachesNothing() {
        val planned = plan(ScrollFeel(), ScrollPurpose.READ, 5)!!
        fun list(vararg can: String) = JSONObject().put("path", "0/1").put("scrollable", true).put("actions", JSONArray(can.toList()))
        ScrollSense.played("c2", ScrollSense.Played("app|short", ScrollPurpose.READ, planned, 200, 2300, density, ScrollFeel(), "0/1", true))
        val after = page(list("ACTION_SCROLL_BACKWARD"), *Array(12) { row("Row ${it + 2}", 400 + it * 150) })
        val felt = ScrollSense.felt("c2", before, after)!!
        assertEquals("It moved 14% of the visible part and is now at the end.", felt.words())
        assertEquals(0, ScrollFeelBook.of(null, "app|short").known)
    }

    @Test fun rowsThatDisagreeGiveNoAnswer() {
        val after = page(*Array(12) { row("Row $it", 400 + it * 100) })
        assertNull(ScrollSeen.outcome(before, after, 200, 2300))
    }

    @Test fun rowsThatReadAlikeAreNotTakenForStandingStill() {
        fun list(vararg at: Int) = page(row("Title", 210), row("Filter", 300), row("Sort", 400), *at.map { row("Available", it) }.toTypedArray())
        assertNull("the alike rows stand elsewhere", ScrollSeen.outcome(list(600, 900, 1200), list(500, 800, 1100), 200, 2300))
        assertEquals(ScrollOutcome.Still, ScrollSeen.outcome(list(600, 900, 1200), list(600, 900, 1200), 200, 2300))
    }

    @Test fun aBannerThatPushesTheRowsDownIsNoScroll() {
        fun list(by: Int) = page(row("Row one", 300 + by), row("Row two", 500 + by), row("Row three", 700 + by), row("Row four", 900 + by), row("Row five", 1100 + by))
        assertNull(ScrollSeen.outcome(list(0), list(40), 200, 2300, forward = true))
        assertEquals(ScrollOutcome.Moved(40f), ScrollSeen.outcome(list(0), list(40), 200, 2300, forward = false))
        assertEquals(ScrollOutcome.Moved(90f), ScrollSeen.outcome(list(0), list(-90), 200, 2300, forward = true))
    }

    @Test fun twoScrollsThatEndTogetherBothCount() {
        val all = (1..4).map { Thread { repeat(50) { ScrollFeelBook.change("a|list") { f -> f.copy(known = f.known + 1) } } } }
        all.forEach(Thread::start); all.forEach(Thread::join)
        assertEquals(200, ScrollFeelBook.of(null, "a|list").known)
    }

    @Test fun aPictureHasNoWordsToGoBy() = assertNull(ScrollSeen.outcome(page(), page(), 200, 2300))

    @Test fun theWholeLoopCorrectsTheFeelAndSaysHowFar() {
        val planned = plan(ScrollFeel(), ScrollPurpose.READ, 5)!!
        ScrollSense.played("c1", ScrollSense.Played("app|list", ScrollPurpose.READ, planned, 200, 2300, density, ScrollFeel()))
        val after = page(*Array(12) { row("Row ${it + 6}", 400 + it * 150) })
        val felt = ScrollSense.felt("c1", before, after)
        assertNotNull(felt)
        assertTrue(abs(felt!!.share!! - 900f / 2100f) < 0.01f)
        assertEquals("It moved 42% of the visible part; nothing was passed over.", felt.words())
        assertEquals(1, ScrollFeelBook.of(null, "app|list").known)
        assertNull("a scroll is judged once", ScrollSense.felt("c1", before, after))
    }
}
