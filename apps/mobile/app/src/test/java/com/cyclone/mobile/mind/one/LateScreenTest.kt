package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.MindToolCall
import com.cyclone.mobile.mind.MindToolResult
import com.cyclone.mobile.mind.MindToolSpec
import com.cyclone.mobile.mind.MindToolbox
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** What a step expects may come a moment after the first change. Looking again is free of side effects; pressing again isn't. */
class LateScreenTest {
    private var clock = 0L
    private var looks = 0
    private var active = true
    private val lines = mutableListOf<String>()

    private inner class Hands(val ok: Boolean = true) : MindToolbox {
        val calls = mutableListOf<String>()
        override fun specs(): List<MindToolSpec> = emptyList()
        override fun execute(call: MindToolCall, arguments: JSONObject): MindToolResult {
            calls += call.name
            return if (ok) MindToolResult("ok", changedScreen = true) else MindToolResult.error("refused")
        }
    }

    /** The page after the tap, by the time since the first look; every look takes 100 ms. */
    private fun engine(hands: Hands, before: StepScreen, page: (Long) -> StepScreen?): StepEngine {
        val eyes = StepEyes { _ ->
            looks++; clock += 100
            if (hands.calls.isEmpty()) before else page(clock)
        }
        return StepEngine(eyes, { _, _ -> error("no model is asked") }, hands, record = { kind, line -> lines += "$kind $line" },
            now = { clock }, driverActive = { active }, settlePause = { clock += 65 })
    }

    private val list = StepScreen("com.example.shop", "Shop", "list", "f0", listOf(StepControl("e1", "Orders", "button")), listOf("Welcome"))
    private val loading = list.copy(pageKey = "load", fingerprint = "f1", controls = emptyList(), texts = listOf("Loading"))
    private val orders = list.copy(pageKey = "orders", fingerprint = "f2", controls = emptyList(), texts = listOf("Your orders"))
    private val open = Step("s", "tap", target = "Orders", expect = Expect.Shows("Your orders"))

    private fun score(s: Step) = Score.start("r", Difficulty.MIND, "Look something up", 1).copy(plan = Plan(1, listOf(Milestone("m", "Find it", listOf(s)))))

    @Test fun `a page that comes late is not a missed step, and the tap is made once`() {
        val hands = Hands()
        val out = engine(hands, list) { if (it < 1_100) loading else orders }.run(open, score(open))
        assertTrue("$out", out is StepOutcome.Done && out.verdict == Verdict.HELD)
        assertEquals(listOf("tap"), hands.calls)
        assertTrue("$lines", lines.any { it.startsWith("late ") })
    }

    @Test fun `a page that is there at once costs no extra look`() {
        val out = engine(Hands(), list) { orders }.run(open, score(open))
        assertTrue("$out", out is StepOutcome.Done)
        assertEquals(2, looks); assertTrue(lines.none { it.startsWith("late ") })
    }

    @Test fun `another page that has come to rest is still a miss, soon`() {
        val hands = Hands()
        val out = engine(hands, list) { orders.copy(fingerprint = "f9", texts = listOf("Help")) }.run(open, score(open))
        assertTrue("$out", out is StepOutcome.Missed)
        assertEquals(listOf("tap"), hands.calls); assertTrue("$clock", clock < 2_000)
    }

    @Test fun `a page that never stops moving is given up after the limit`() {
        val out = engine(Hands(), list) { loading.copy(fingerprint = "m$it") }.run(open, score(open))
        assertTrue("$out", out is StepOutcome.Missed)
        assertTrue("$clock", clock in 2_000..3_300); assertTrue("$looks", looks <= 2 + StepEngine.LATE_LOOKS)
    }

    @Test fun `a tap that did nothing is known quickly`() {
        val out = engine(Hands(), list) { list }.run(open, score(open))
        assertTrue("$out", out is StepOutcome.Missed)
        assertTrue("$clock", clock <= 1_400)
    }

    @Test fun `an app that starts slowly gets the whole time`() {
        val home = list.copy(packageName = "com.example.home", appLabel = "Home", fingerprint = "h")
        val start = Step("s", "open_app", args = mapOf("app" to "Shop"))
        val out = engine(Hands(), home) { if (it < 1_900) home else list }.run(start, score(start))
        assertTrue("$out", out is StepOutcome.Done)
    }

    @Test fun `a refused tap, a missing fact, a stopped run and a private screen are not waited for`() {
        assertTrue(engine(Hands(ok = false), list) { loading }.run(open, score(open)) is StepOutcome.Missed); assertEquals(2, looks)
        looks = 0; clock = 0
        val fact = open.copy(expect = Expect.HasFact("price"))
        assertTrue(engine(Hands(), list) { loading }.run(fact, score(fact)) is StepOutcome.Missed); assertEquals(2, looks)
        looks = 0; clock = 0
        engine(Hands(), list) { loading.copy(sensitive = true) }.run(open, score(open)); assertEquals(2, looks)
        looks = 0; clock = 0; active = false
        engine(Hands(), list) { loading }.run(open, score(open)); assertEquals(2, looks)
    }
}
