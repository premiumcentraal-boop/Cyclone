package com.cyclone.mobile.mind.one

import com.cyclone.mobile.decisions.DAnswer
import com.cyclone.mobile.decisions.DReply
import com.cyclone.mobile.mind.MindToolCall
import com.cyclone.mobile.mind.MindToolResult
import com.cyclone.mobile.mind.MindToolSpec
import com.cyclone.mobile.mind.MindToolbox
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * What stands in the way on ordinary screens, whatever the task: something that covers only part of the page, several
 * things that would all do, and a Back that would close what was just opened. No app or site is named in the code.
 */
class EverydayObstaclesTest {
    private class Hands : MindToolbox {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        override fun specs(): List<MindToolSpec> = emptyList()
        override fun execute(call: MindToolCall, arguments: JSONObject): MindToolResult {
            calls += call.name to arguments
            return MindToolResult("ok", changedScreen = true, screenProof = "another screen is showing")
        }
        val names get() = calls.map { it.first }
        fun ref(i: Int) = calls[i].second.optString("ref")
    }

    private class Screens(vararg screens: StepScreen) {
        private val queue = ArrayDeque(screens.toList())
        private var last: StepScreen? = null
        val eyes = StepEyes { _ -> (queue.removeFirstOrNull() ?: last)?.also { last = it } }
    }

    private fun score(vararg steps: Step) = Score.start("r", Difficulty.MIND, "Look something up", 1)
        .copy(plan = Plan(1, listOf(Milestone("m1", "Find it", steps.toList()))))

    private fun reply(next: String, sure: Double = 0.95, rev: String? = null, popup: String = "none", dismiss: String = "none",
                      blocked: String = "none", inWay: Double? = null, anyOf: Double? = null, judged: Map<String, Double> = emptyMap(),
                      spread: Map<String, Double> = mapOf(next to sure)) = DReply(buildMap {
        put("next", DAnswer.Choice(next, sure, spread))
        rev?.let { put("next_rev", DAnswer.Choice(it, sure, spread)) }
        put("fits_plan", DAnswer.Noul(0.95)); put("surprise", DAnswer.Noul(0.05))
        put("blocked_by", DAnswer.Choice(blocked, 0.9, emptyMap()))
        put("popup", DAnswer.Choice(popup, 0.9, emptyMap())); put("popup_dismiss", DAnswer.Choice(dismiss, 0.9, emptyMap()))
        put("divergence", DAnswer.Score(0.0, 0.9, emptyMap()))
        inWay?.let { put("in_the_way", DAnswer.Noul(it)) }
        anyOf?.let { put("any_of", DAnswer.Noul(it)) }
        judged.forEach { (ref, yes) -> put("is_$ref", DAnswer.Noul(yes)) }
    })

    private fun engine(screens: Screens, hands: Hands, vararg answers: DReply): StepEngine {
        var i = 0
        return StepEngine(screens.eyes, { _, a -> listOf(FusedBoard.read(answers[minOf(i++, answers.lastIndex)], a)) }, hands)
    }

    private val article = StepScreen("com.example.reader", "Reader", "article", "f1", listOf(
        StepControl("e1", "Next page of the story", "button"), StepControl("e2", "Close", "button"), StepControl("e3", "Shop now", "button")), listOf("Chapter 1"))
    private val after = article.copy(pageKey = "next", fingerprint = "f2", texts = listOf("Chapter 2"))
    private val turn = Step("s", "tap", target = "forward")

    // ---- something covers part of the screen ---------------------------------------------------------------------------

    @Test fun `a strip that leaves the step's control free is left alone`() {
        for (kind in listOf("ad", "cookie_banner", "rating_prompt", "update_prompt", "other")) {
            val hands = Hands()
            val out = engine(Screens(article, article, after), hands, reply("e1", popup = kind, dismiss = "e2", inWay = 0.05)).run(turn, score(turn))
            assertTrue("$kind: $out", out is StepOutcome.Done)
            assertEquals(listOf("tap"), hands.names); assertEquals("e1", hands.ref(0))
        }
    }

    @Test fun `something in the way is still closed first, and what can't be closed still goes to the mind`() {
        val hands = Hands()
        val out = engine(Screens(article, article, article, article, after), hands,
            reply("e1", popup = "ad", dismiss = "e2", inWay = 0.9), reply("e1")).run(turn, score(turn))
        assertTrue("$out", out is StepOutcome.Done)
        assertEquals(listOf("e2", "e1"), listOf(hands.ref(0), hands.ref(1)))
        val stuck = Hands()
        val asks = engine(Screens(article), stuck, reply("e1", popup = "ad", inWay = 0.9)).run(turn, score(turn))
        assertTrue(asks is StepOutcome.NeedsMind && asks.trigger == "popup")
        assertTrue(stuck.calls.isEmpty())
    }

    @Test fun `an unsure pick or an unanswered question never walks past an interruption`() {
        for (r in listOf(reply("e1", popup = "ad"), reply("e1", sure = 0.5, popup = "ad", inWay = 0.02),
            reply(FusedBoard.SCROLL_DOWN, popup = "ad", inWay = 0.4), reply("e1", popup = "ad", inWay = 0.5))) {
            val hands = Hands()
            val out = engine(Screens(article), hands, r).run(turn, score(turn))
            assertTrue("$out", out is StepOutcome.NeedsMind && out.trigger == "popup")
            assertTrue(hands.calls.isEmpty())
        }
    }

    @Test fun `a permission, a login or a payment wall always stops the crew`() {
        val hands = Hands()
        val asks = engine(Screens(article), hands, reply("e1", popup = "permission_prompt", inWay = 0.01)).run(turn, score(turn))
        assertTrue(asks is StepOutcome.NeedsMind && asks.trigger == "popup")
        for (kind in listOf("login", "permission", "error", "paywall")) {
            val out = engine(Screens(article), hands, reply("e1", blocked = kind, inWay = 0.01)).run(turn, score(turn))
            assertTrue("$kind: $out", out is StepOutcome.Blocked)
        }
        assertTrue(hands.calls.isEmpty())
    }

    @Test fun `a menu the step itself works in is no obstacle`() {
        val hands = Hands()
        val out = engine(Screens(article, article, after), hands, reply("e1", blocked = "dialog", inWay = 0.05)).run(turn, score(turn))
        assertTrue("$out", out is StepOutcome.Done)
        val blocked = engine(Screens(article), Hands(), reply("e1", blocked = "dialog", inWay = 0.9)).run(turn, score(turn))
        assertTrue(blocked is StepOutcome.Blocked)
    }

    @Test fun `the mind is asked once about the same interruption, not at every try`() {
        val hands = Hands()
        val e = engine(Screens(article, article, article, article, after), hands, reply("e1", popup = "ad", inWay = 0.6))
        val first = e.run(turn, score(turn))
        assertTrue(first is StepOutcome.NeedsMind && first.trigger == "popup")
        // The mind said: go on with this step.
        val second = e.run(turn, score(turn))
        assertTrue("$second", second is StepOutcome.Done)
        assertEquals("e1", hands.ref(0))
    }

    @Test fun `a control that sends or pays keeps its barrier whatever covers the page`() {
        val pay = article.copy(controls = article.controls + StepControl("e4", "Send", "button"))
        val step = Step("s", "tap", target = "forward")
        val hands = Hands()
        val out = engine(Screens(pay), hands, reply("e4", popup = "ad", inWay = 0.01)).run(step, score(step))
        assertFalse("$out", out is StepOutcome.Done)
        assertTrue(hands.calls.isEmpty())
    }

    // ---- several things that would all do ------------------------------------------------------------------------------

    private val shelf = StepScreen("com.example.gallery", "Gallery", "grid", "g1", listOf(
        StepControl("e1", "Boat on a lake photo", "image"), StepControl("e2", "Lake at dawn photo", "image"),
        StepControl("e3", "Lake in winter photo", "image"), StepControl("e4", "Filters", "button")), listOf("Results"))
    private val opened = shelf.copy(pageKey = "photo", fingerprint = "g2")
    private val any = Step("p", "tap", target = "a photo of a lake")

    @Test fun `when any of them will do, one is picked`() {
        val hands = Hands()
        val torn = reply("e1", sure = 0.4, rev = "e3", anyOf = 0.95, judged = mapOf("e1" to 0.9, "e2" to 0.9),
            spread = mapOf("e1" to 0.4, "e2" to 0.3, "e3" to 0.28, FusedBoard.WAIT to 0.02))
        val out = engine(Screens(shelf, shelf, opened), hands, torn).run(any, score(any))
        assertTrue("$out", out is StepOutcome.Done)
        assertEquals("e1", hands.ref(0))
    }

    @Test fun `two models that each picked another good one is no quarrel`() {
        val hands = Hands()
        val e = StepEngine(Screens(shelf, shelf, opened).eyes, { _, a -> listOf(
            FusedBoard.read(reply("e1", rev = "e1", anyOf = 0.95, judged = mapOf("e1" to 0.9)), a),
            FusedBoard.read(reply("e2", rev = "e2", anyOf = 0.95, judged = mapOf("e2" to 0.9)), a)) }, hands)
        val out = e.run(any, score(any))
        assertTrue("$out", out is StepOutcome.Done)
        assertEquals("e1", hands.ref(0))
    }

    @Test fun `when it matters which one, look-alikes still go to the mind`() {
        val same = mapOf("e1" to 0.9, "e2" to 0.9)
        for (r in listOf(reply("e1", judged = same, anyOf = 0.1), reply("e1", judged = same), reply("e1", rev = "e2", anyOf = 0.5),
            // Any would do, but the pick itself doesn't fit, or the models lean to no control at all.
            reply("e1", anyOf = 0.95, judged = mapOf("e1" to 0.2)),
            reply("e1", rev = FusedBoard.SCROLL_DOWN, anyOf = 0.95),
            reply("e1", sure = 0.3, rev = "e2", anyOf = 0.95, spread = mapOf("e1" to 0.3, FusedBoard.NEEDS_MIND to 0.7)))) {
            val hands = Hands()
            val out = engine(Screens(shelf), hands, r).run(any, score(any))
            assertTrue("$out", out is StepOutcome.NeedsMind)
            assertTrue(hands.calls.isEmpty())
        }
    }

    @Test fun `any of them is never asked or used where a move can't be taken back`() {
        val gated = any.copy(risk = Risk.GATED)
        val ask = FusedBoard.Ask("g", "m", gated, shelf, shelf.controls, tripwire = true)
        assertFalse("any_of" in FusedBoard.request(ask).questions)
        assertNotNull(FusedBoard.doubt(reply("e1", rev = "e2", anyOf = 0.99), ask))
        assertTrue("any_of" in FusedBoard.request(ask.copy(step = any, tripwire = false)).questions)
    }

    // ---- Back that would close what was just opened --------------------------------------------------------------------

    private val home = StepScreen("com.example.launcher", "Home", "home", "h", emptyList(), listOf("Apps"))
    private val open = Step("o", "open_link", args = mapOf("url" to "https://example.org/story"))

    @Test fun `the crew's own Back never closes the page the plan just opened`() {
        val hands = Hands()
        val e = engine(Screens(home, article), hands, reply(FusedBoard.BACK))
        assertTrue(e.run(open, score(open, turn)) is StepOutcome.Done)
        val out = e.run(turn, score(open, turn))
        assertTrue("$out", out is StepOutcome.NeedsMind)
        assertEquals(listOf("open_link"), hands.names)
    }

    @Test fun `one page further, Back is an ordinary way back`() {
        val hands = Hands()
        val e = engine(Screens(home, article, article, after, after, article, article, after), hands, reply("e1"), reply(FusedBoard.BACK), reply("e1"))
        assertTrue(e.run(open, score(open, turn)) is StepOutcome.Done)
        assertTrue(e.run(turn, score(open, turn)) is StepOutcome.Done)
        val again = turn.copy(id = "s2")
        e.run(again, score(open, turn, again))
        assertTrue("${hands.names}", "back" in hands.names)
    }

    @Test fun `a Back the plan wrote itself is carried out`() {
        val hands = Hands()
        val e = engine(Screens(home, article, article, home), hands, reply("e1"))
        e.run(open, score(open))
        val back = Step("b", "back")
        assertTrue(e.run(back, score(open, back)) is StepOutcome.Done)
        assertEquals(listOf("open_link", "back"), hands.names)
    }

    // ---- moving with a finger ------------------------------------------------------------------------------------------

    @Test fun `a plan can swipe, and a swipe that changes nothing is not called done`() {
        val hands = Hands()
        val swipe = Step("w", "swipe", args = mapOf("direction" to "left", "distance" to "short"))
        val out = StepEngine(Screens(shelf, opened).eyes, { _, _ -> error("no question needed") }, hands).run(swipe, score(swipe))
        assertTrue("$out", out is StepOutcome.Done)
        assertEquals("swipe", hands.names.single()); assertEquals("left", hands.calls[0].second.getString("direction"))
        assertTrue("swipe" in OneMindPrompt.FORMAT)
        val still = object : MindToolbox {
            override fun specs(): List<MindToolSpec> = emptyList()
            override fun execute(call: MindToolCall, arguments: JSONObject) = MindToolResult("Swiped")
        }
        val missed = StepEngine(Screens(shelf).eyes, { _, _ -> emptyList() }, still).run(swipe, score(swipe))
        assertTrue("$missed", missed is StepOutcome.Missed)
        // Words that changed on the same screen: a next card, or only an advert. Not a miss, and not called proven.
        val same = shelf.copy(identity = "one"); val next = same.copy(texts = listOf("Results", "2 of 9"), fingerprint = "g9")
        val open = StepEngine(Screens(same, next).eyes, { _, _ -> emptyList() }, still).run(swipe, score(swipe))
        assertEquals("$open", Verdict.UNKNOWN, (open as? StepOutcome.Done)?.verdict)
    }
}
