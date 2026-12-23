package com.cyclone.mobile.mind.one

import com.cyclone.mobile.ai.CatalogReasoning
import com.cyclone.mobile.mind.MindModel
import com.cyclone.mobile.mind.MindModelReply
import com.cyclone.mobile.mind.MindModelRequest
import com.cyclone.mobile.mind.MindToolCall
import com.cyclone.mobile.mind.MindToolResult
import com.cyclone.mobile.mind.MindToolSpec
import com.cyclone.mobile.mind.MindToolbox
import com.cyclone.mobile.mind.OpenRouterMindModel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Driver 9.2: fewer needless thoughts, and a plan that is read however it is laid out. */
class Driver92Test {
    @Test fun aSettingIsNeverAWayAroundAnObstacle() {
        assertTrue(OneMindPrompt.RULES.contains("only when the goal asks for that setting"))
    }

    // ---- reading a plan -------------------------------------------------------------------------------------------------

    @Test fun `a plan is read when it is laid out over several lines, in a list or in one object`() {
        val spread = """
            {
              "milestone": "Open the page"
            }
            {
              "step": "open_app",
              "args": {"app": "Notes {draft}"},
              "expect": {"app": "Notes"}
            }
            {"done": {"shows": "Saved"}}
        """.trimIndent()
        val list = """[{"milestone":"Open the page"},{"step":"open_app","args":{"app":"Notes"},"expect":{"app":"Notes"}},{"done":{"shows":"Saved"}}]"""
        val one = """{"decision":"replan","why":"a new way","milestones":[{"milestone":"Open the page","steps":[{"step":"open_app","args":{"app":"Notes"}},{"step":"tap","target":"New"}]}],"done":{"shows":"Saved"}}"""
        listOf(spread, list, one).forEach { text ->
            val reply = WakeReply.read(text, "Goal")
            assertEquals(text, WakeReply.Kind.REPLAN, reply.kind)
            assertEquals(text, "Open the page", reply.plan!!.milestones.single().title)
            assertEquals("open_app", reply.plan!!.steps.first().action)
        }
        assertEquals("a new way", WakeReply.read(one, "Goal").why)
        assertEquals(listOf("open_app", "tap"), WakeReply.read(one, "Goal").plan!!.steps.map { it.action })
    }

    @Test fun `half a plan gives the steps that arrived and prose gives none`() {
        val cut = WakeReply.read("[{\"step\":\"open_app\",\"args\":{\"app\":\"Notes\"}},\n{\"step\":\"tap\",\"targ", "Goal")
        assertEquals(1, cut.plan!!.steps.size)
        assertNull(WakeReply.read("I would open {the app} first and then \"look\".", "Goal").plan)
        assertNull(WakeReply.read("", "Goal").plan)
    }

    // ---- the model's answer ---------------------------------------------------------------------------------------------

    @Test fun `the reply says why it ended, what was cached and what went into thinking`() {
        val reply = OpenRouterMindModel.parse(JSONObject("""{"choices":[{"finish_reason":"length","message":{"content":null}}],
            "usage":{"prompt_tokens":900,"completion_tokens":8192,"cost":0.01,"prompt_tokens_details":{"cached_tokens":640},
            "completion_tokens_details":{"reasoning_tokens":8192}}}"""))
        assertTrue(reply.cutOff)
        assertEquals("", reply.text)
        assertEquals(640, reply.usage.cachedTokens)
        assertEquals(8192, reply.usage.reasoningTokens)
        assertFalse(OpenRouterMindModel.parse(JSONObject("""{"choices":[{"message":{"content":"ok"}}]}""")).cutOff)
    }

    @Test fun `a model that thinks long gets room for its answer too`() {
        val efforts = CatalogReasoning(listOf("low", "medium", "high", "max"), "medium", false, true, false)
        assertEquals(8_192, OpenRouterMindModel.answerRoom(efforts, "low"))
        assertEquals(16_384, OpenRouterMindModel.answerRoom(efforts, "medium"))
        assertEquals(32_768, OpenRouterMindModel.answerRoom(efforts, "max"))
        assertEquals("it doesn't think", 8_192, OpenRouterMindModel.answerRoom(null, "max"))
        assertEquals("its own default", 16_384, OpenRouterMindModel.answerRoom(efforts, null))
    }

    // ---- how hard to think ----------------------------------------------------------------------------------------------

    private class Script(vararg replies: MindModelReply) {
        val queue = ArrayDeque(replies.toList())
        val efforts = mutableListOf<Effort>()
        val asked = mutableListOf<String>()
        fun model(effort: Effort) = object : MindModel {
            override val id = "test/model"
            override val label = "Test model"
            override val vision = false
            override fun complete(request: MindModelRequest): MindModelReply {
                efforts += effort
                asked += request.messages.getJSONObject(request.messages.length() - 1).get("content").toString()
                return queue.removeFirstOrNull() ?: MindModelReply("""{"decision":"give_up","summary":"the script ran out"}""", emptyList())
            }
        }
    }

    private object Owner : OwnerLine {
        override fun ask(question: String, choices: List<String>): String? = null
        override fun checkIn(reason: String): CheckIn = CheckIn.Stop
    }

    private class Hitches(val script: (Step) -> StepOutcome) : Crew {
        override fun run(step: Step, score: Score) = script(step)
        override fun actAt(barrier: StepOutcome.AtBarrier, score: Score) = StepOutcome.Done(barrier.step, Verdict.HELD, 0)
        override fun look(image: Boolean) = StepScreen("com.notes", "Notes", "n", "f", listOf(StepControl("e1", "New")), listOf("Notes"))
        override fun check(expect: Expect, score: Score) = Verdict.HELD
        override fun done(score: Score, screen: StepScreen?) = 0.95
        override fun undo(moves: Int) = Unit
    }

    private fun said(text: String, finish: String = "stop") = MindModelReply(text, emptyList(), finish = finish)
    private fun step(target: String) = """{"step":"tap","target":"$target","expect":{"shows":"$target"}}"""
    private fun run(script: Script, crew: Crew, goal: String = "Write a note") =
        Conductor("run-1", goal, Profile.MIND, crew, script::model, Owner, null, Compactor(), glanceRunner = { it() }, clock = { 1_000L }).run()

    @Test fun `a first plan that ran into its limit is asked again briefly, with little thinking`() {
        val script = Script(said("", "length"), said(step("New") + "\n{\"done\":{\"shows\":\"New\"}}"))
        val result = run(script, Hitches { StepOutcome.Done(it, Verdict.HELD, 0) })
        assertEquals(RunEnd.DONE, result.end)
        assertEquals(listOf(Effort.OWNER, Effort.LOW), script.efforts.take(2))
        assertTrue(script.asked[1], script.asked[1].contains("length limit"))
    }

    @Test fun `the first hitch gets a quick answer, the next one without progress the full thought`() {
        val script = Script(said(step("A") + "\n{\"done\":{\"shows\":\"C\"}}"), said("{\"decision\":\"adjust\"}\n" + step("B")), said("{\"decision\":\"adjust\"}\n" + step("C")))
        run(script, Hitches { if (it.target == "C") StepOutcome.Done(it, Verdict.HELD, 0) else StepOutcome.Missed(it, "nothing happened") })
        assertEquals(listOf(Effort.OWNER, Effort.LOW, Effort.OWNER), script.efforts.take(3))
    }

    @Test fun `proven progress makes the next hitch a new one`() {
        val script = Script(said(step("A") + "\n{\"done\":{\"shows\":\"D\"}}"), said("{\"decision\":\"adjust\"}\n" + step("B") + "\n" + step("C")), said("{\"decision\":\"adjust\"}\n" + step("D")))
        run(script, Hitches { if (it.target in setOf("B", "D")) StepOutcome.Done(it, Verdict.HELD, 0) else StepOutcome.Missed(it, "nothing happened") })
        assertEquals(listOf(Effort.OWNER, Effort.LOW, Effort.LOW), script.efforts.take(3))
    }

    // ---- what proves the goal -------------------------------------------------------------------------------------------

    @Test fun `an app the goal never named is no part of its proof`() {
        val saved = Expect.Described("the picture is saved")
        val done = Expect.All(listOf(Expect.AppIs("Files"), saved))
        assertEquals(saved, Conductor.goalProof(done, "Save one picture to this phone"))
        assertEquals("the goal names it", done, Conductor.goalProof(done, "Open the picture in Files"))
        assertEquals("nothing else to check", Expect.AppIs("Files"), Conductor.goalProof(Expect.AppIs("Files"), "Save one picture"))
        val onlyApps = Expect.All(listOf(Expect.AppIs("Files")))
        assertEquals(onlyApps, Conductor.goalProof(onlyApps, "Save one picture"))
        assertFalse("still not proof by itself", Conductor.doneConfirmed(Verdict.UNKNOWN, Conductor.strong(saved), null))
    }

    // ---- the same control twice -------------------------------------------------------------------------------------------

    @Test fun `a control and its own frame are one thing, a different button inside it is not`() {
        val frame = StepControl("e1", "holiday.jpg", "row", box = listOf(0, 100, 1000, 300))
        val picture = StepControl("e2", "holiday.jpg", "button", box = listOf(20, 120, 180, 280))
        val delete = StepControl("e3", "Delete", "button", box = listOf(800, 120, 980, 280))
        val next = StepControl("e4", "holiday.jpg", "row", box = listOf(0, 300, 1000, 500))
        assertTrue(frame.sameThing(picture) && picture.sameThing(frame))
        assertFalse(frame.sameThing(delete))
        assertFalse("another item with the same name", frame.sameThing(next))
        assertFalse("not known where it is", frame.sameThing(picture.copy(box = null)))
    }

    // ---- an unexpected page -------------------------------------------------------------------------------------------------

    private class Hands : MindToolbox {
        val calls = mutableListOf<String>()
        override fun specs(): List<MindToolSpec> = emptyList()
        override fun execute(call: MindToolCall, arguments: JSONObject): MindToolResult { calls += "${call.name} ${arguments.optString("ref")}"; return MindToolResult("ok", changedScreen = true) }
    }

    private fun reading(next: String, sure: Double, doubt: String? = null) = FusedBoard.Reading(next, sure, 0.9, 0.95, null, "none", "none", null, 0,
        emptySet(), emptySet(), emptyMap(), null, doubt)

    private fun surprised(step: Step, reading: FusedBoard.Reading): Pair<StepOutcome, List<String>> {
        val page = StepScreen("com.notes", "Notes", "n", "f1", listOf(StepControl("e1", "Open menu"), StepControl("e2", "Browse all")), listOf("Notes"))
        val hands = Hands()
        val engine = StepEngine({ if (hands.calls.isEmpty()) page else page.copy(fingerprint = "f2", pageKey = "n2", texts = listOf("All notes")) },
            { _, _ -> listOf(reading, reading) }, hands, Breaker(), settlePause = {})
        return engine.run(step, Score.start("r", Difficulty.MIND, "Show all notes", 1).copy(plan = Plan(1, listOf(Milestone("m", "m", listOf(step)))))) to hands.calls
    }

    @Test fun `an unexpected page doesn't stop a step whose control is clear and can be taken back`() {
        val step = Step("s1", "tap", target = "the list of everything", expect = Expect.Shows("All notes"))
        val (going, pressed) = surprised(step, reading("e2", 0.95))
        assertTrue("$going", going is StepOutcome.Done)
        assertEquals(listOf("tap e2"), pressed)
    }

    @Test fun `it still stops when the control is in doubt or the move can't be taken back`() {
        val step = Step("s1", "tap", target = "the list of everything", expect = Expect.Shows("All notes"))
        listOf(surprised(step, reading("e2", 0.4)), surprised(step, reading("e2", 0.95, "another control also looks like the step")),
            surprised(step.copy(risk = Risk.GATED), reading("e2", 0.95))).forEach { (outcome, pressed) ->
            assertEquals("surprise", (outcome as StepOutcome.NeedsMind).trigger)
            assertTrue(pressed.isEmpty())
        }
        assertNotNull(step)
    }
}
