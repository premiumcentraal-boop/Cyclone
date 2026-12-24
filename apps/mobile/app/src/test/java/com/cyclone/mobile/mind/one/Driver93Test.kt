package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.MindConversation
import com.cyclone.mobile.mind.MindMessage
import com.cyclone.mobile.mind.MindModel
import com.cyclone.mobile.mind.MindModelReply
import com.cyclone.mobile.mind.MindModelRequest
import com.cyclone.mobile.mind.MindToolCall
import com.cyclone.mobile.mind.MindToolResult
import com.cyclone.mobile.mind.MindToolSpec
import com.cyclone.mobile.mind.MindUsage
import com.cyclone.mobile.runtime.background.TaskPhase
import com.cyclone.mobile.runtime.background.WorkspaceTaskUi
import com.cyclone.mobile.task.TaskEngine
import com.cyclone.mobile.ui.overlay.LedgerProgress
import com.cyclone.mobile.ui.overlay.LedgerRole
import com.cyclone.mobile.agent.contract.AgentElementCandidate
import com.cyclone.mobile.agent.contract.AgentPageCard
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Driver 9.3: act first, prove after. */
class Driver93Test {
    private class Model(vararg replies: String) : MindModel {
        override val id = "test/model"
        override val label = "Test model"
        override val vision = true
        val queue = ArrayDeque(replies.toList())
        var calls = 0
        override fun complete(request: MindModelRequest): MindModelReply {
            calls++
            return MindModelReply(queue.removeFirstOrNull() ?: """{"decision":"give_up","summary":"the script ran out"}""", emptyList(), usage = MindUsage(10, 1, 0.001))
        }
    }

    private class FakeCrew(val script: (Step) -> StepOutcome = { StepOutcome.Done(it, Verdict.HELD, 0) }) : Crew {
        val runs = mutableListOf<Step>()
        val yes = ArrayDeque<Double?>()
        var recovers = 0
        override fun run(step: Step, score: Score): StepOutcome { runs += step; return script(step) }
        override fun actAt(barrier: StepOutcome.AtBarrier, score: Score) = StepOutcome.Done(barrier.step, Verdict.HELD, 0)
        override fun look(image: Boolean) = StepScreen("com.notes", "Notes", "n", "f", listOf(StepControl("e1", "New"), StepControl("e7", "Save")), listOf("Notes"))
        override fun check(expect: Expect, score: Score) = Verdict.HELD
        override fun done(score: Score, screen: StepScreen?): Double? = if (yes.isEmpty()) 0.95 else yes.removeFirst()
        override fun undo(moves: Int) = Unit
        override fun recover(): String? { recovers++; return "went back" }
    }

    private class Owner : OwnerLine {
        val said = ArrayDeque<String>()
        val changed = ArrayDeque<String>()
        private fun drain(q: ArrayDeque<String>) = buildList { while (q.isNotEmpty()) add(q.removeFirst()) }
        override fun messages() = drain(said)
        override fun steers() = drain(changed)
        override fun ask(question: String, choices: List<String>): String? = null
        override fun checkIn(reason: String): CheckIn = CheckIn.Stop
    }

    private class FakeWheel(vararg val drives: (MindConversation, WheelRun) -> WheelEnd) : Wheel {
        val whys = mutableListOf<String>()
        override fun specs() = listOf(MindToolSpec("tap", "Tap"))
        override fun drive(conversation: MindConversation, why: String): WheelEnd = error("the run around the wheel is part of the drive")
        override fun drive(conversation: MindConversation, why: String, run: WheelRun): WheelEnd {
            whys += why
            return drives.getOrNull(whys.size - 1)?.invoke(conversation, run) ?: WheelEnd.GaveUp("the wheel ran out")
        }
    }

    private var now = 0L
    private fun conductor(model: MindModel, crew: Crew, wheel: Wheel, owner: OwnerLine = Owner(), listener: ConductorListener = object : ConductorListener {},
                          workingMs: Long? = null, profile: Profile = Profile.MIND, start: Score? = null, resumed: MindConversation? = null) =
        Conductor("r", "Write a note", profile, crew, { model }, owner, wheel, clock = { now }, listener = listener, workingMs = workingMs,
            start = start, resumed = resumed, sleep = {}, wheelFirst = true)

    private val rest = """{"milestone":"rest"}
        {"step":"tap","target":"Save"}"""

    @Test fun `six live moves use fixed labels and only successful predecessors get a check`() {
        val history = WheelHistory()
        val card = WorkspaceTaskUi("task", app = "Mind", packageName = "", goal = "Write a note",
            phase = TaskPhase.WORKING, engine = TaskEngine.MIND)
        val seen = mutableListOf<String>()
        val listener = object : ConductorListener {
            override fun onScore(score: Score) {
                val moves = history.recent
                if (moves.isEmpty() || seen.size == 6) return
                val rows = LedgerProgress.read(card.copy(semanticSteps = LedgerProgress.wheelSteps(moves)), false).rows
                assertFalse(rows.toString().contains("secret-123"))
                assertFalse(rows.toString().contains("No step details yet"))
                assertEquals(seen.isNotEmpty() && seen.size != 3, rows.any { it.role == LedgerRole.VERIFIED })
                seen += rows.single { it.role == LedgerRole.CURRENT }.label
            }
        }
        val wheel = FakeWheel({ talk, run ->
            listOf("open_app", "type_text", "tap", "scroll", "screen_read", "task_finish").forEachIndexed { i, tool ->
                talk.add(MindMessage.Tool("c$i", tool, "page secret-123", "Typed secret-123"))
                run.moved("Typed secret-123", i != 2)
                assertEquals(i + 1, seen.size)
            }
            WheelEnd.Finished("ok")
        })
        Conductor("r", "Write a note", Profile.MIND, FakeCrew(), { Model() }, Owner(), wheel,
            listener = listener, wheelFirst = true, wheelHistory = history, wheelApp = { "Notes" }).run()
        assertEquals(listOf("Opening Notes", "Typing", "Selecting a control", "Scrolling", "Looking at the page",
            "Checking the result"), seen)
    }

    @Test fun `a typed phrase repeated as a suggestion never enters the book`() {
        val page = routePage("Find Cedar Trail", "Directions")
        val recorder = RouteRecorder({ page }, { "Maps" })
        val talk = MindConversation(listOf(MindMessage.Assistant("", listOf(
            MindToolCall("c", "type_text", JSONObject().put("text", "cedar trail").toString())))))
        recorder.beginTurn()
        recorder.moved("type_text", "Typed 11 characters", true)
        recorder.moved("tap", "Tapped e1 \"Find Cedar Trail\"", true)
        recorder.moved("tap", "Tapped e2 \"Directions\"", true)
        assertEquals(listOf("", "Directions"), recorder.forBook(talk).map { it.name })
    }

    private fun routePage(vararg names: String) = AgentPageCard("obs", 1, true, 1, "sample.notes", null,
        "page", "structure", "content", "fingerprint", JSONObject(), JSONObject().put("text", "hidden page"),
        JSONObject(), names.mapIndexed { i, name ->
            AgentElementCandidate("id$i", "obs", name, "", "button", "semantic", 1.0, JSONObject())
        }, JSONArray())

    @Test fun `a checked wheel run gives only a matching first briefing one route note`() {
        val page = routePage("New")
        val recorder = RouteRecorder({ page }, { "Notes" })
        val firstWheel = FakeWheel({ talk, run ->
            run.spent(Model(), MindModelReply("", emptyList()), 1)
            talk.add(MindMessage.Tool("c", "tap", "Tapped", "Tapped e1 \"New\"."))
            run.moved("Tapped e1 \"New\". The screen changed.", true)
            run.turnEnded()
            WheelEnd.Finished("ok")
        })
        val first = Conductor("a", "Write a note", Profile.MIND, FakeCrew(), { Model() }, Owner(), firstWheel,
            wheelFirst = true, wheelHistory = WheelHistory(recorder)).run()
        assertEquals(RunEnd.DONE, first.end)
        val book = Recipes.after(emptyMap(), first.score, first.end, 1, false, recorder.moves)
        val route = Recipes.decode(Recipes.encode(book)).getValue(Recipes.key("Write a note")) as Route
        assertEquals("New", route.moves.single().name)
        assertEquals("button", route.moves.single().role)
        for (end in listOf(RunEnd.UNCONFIRMED, RunEnd.FAILED, RunEnd.STOPPED, RunEnd.GAVE_UP, RunEnd.CANCELLED, RunEnd.PAUSED)) {
            assertTrue(Recipes.after(emptyMap(), first.score, end, 2, false, recorder.moves).isEmpty())
            assertEquals(end == RunEnd.UNCONFIRMED || end == RunEnd.FAILED,
                Recipes.after(book, first.score, end, 2, true, recorder.moves).isEmpty())
        }
        assertTrue(Recipes.after(emptyMap(), first.score.steer("Read mail", 3), RunEnd.DONE, 4, false, recorder.moves).isEmpty())
        for (goal in listOf("Write a note", "Read mail")) {
            var briefing = ""
            val wheel = FakeWheel({ talk, _ ->
                briefing = talk.all().filterIsInstance<MindMessage.User>().first().text
                WheelEnd.Finished("ok")
            })
            val crew = FakeCrew()
            val next = Conductor("b", goal, Profile.MIND, crew, { Model() }, Owner(), wheel, wheelFirst = true, route = route)
            val result = next.run()
            assertEquals(RunEnd.DONE, result.end)
            val matching = goal == "Write a note"
            assertEquals(if (matching) 1 else 0, briefing.split("This request worked before on this phone.").size - 1)
            assertEquals(matching, briefing.contains("The screen decides; leave the route when it differs."))
            assertEquals(matching, next.usedRoute)
            assertEquals(matching, result.score.events.any { it.kind == "recipe" })
            assertTrue(crew.runs.isEmpty())
        }
        val record = com.cyclone.mobile.mind.modes.RunRecord.build(1, recipe = true, recipeKind = "route")
        assertTrue(record.getBoolean("recipe"))
        assertEquals("route", record.getString("recipeKind"))
    }

    @Test fun `route file excludes private screens inputs contacts approvals and failed moves`() {
        val page = routePage("Search", "123-456-7890", "test@example.org", "Allow", "Send")
        var current = page
        val recorder = RouteRecorder({ current }, { "Notes" })
        recorder.beginTurn()
        recorder.moved("open_app", "Opened Notes", true)
        recorder.moved("type_text", "Typed secret-123 on hidden page", true)
        recorder.moved("tap", "Tapped e1 \"Search\"", true)
        for (label in listOf("123-456-7890", "test@example.org", "Allow", "Send", "unknown page text"))
            recorder.moved("tap", "Tapped e2 \"$label\"", true)
        recorder.moved("owner_ask", "The owner approved", true)
        recorder.moved("back", "failed", false)
        recorder.moved("scroll", "Scrolled down", true)
        recorder.moved("scroll", "Scrolled down", true)
        recorder.moved("scroll", "Scrolled up", true)
        current = routePage("Private").also { it.controls.single().evidence.put("password", true) }
        recorder.moved("home", "private destination", true)
        current = page
        recorder.moved("home", "private source", true)
        assertEquals(listOf("open_app", "type_text", "tap", "scroll", "scroll"), recorder.moves.map { it.tool })
        repeat(30) { recorder.moved("screen_read", "hidden page", true) }
        assertEquals(25, recorder.moves.size)
        val score = Score.start("r", Difficulty.MIND, "Find my note", 0).event("wheel", "start", 1)
            .event("move", "secret-123 test@example.org 123-456-7890", 2)
        val book = Recipes.after(emptyMap(), score, RunEnd.DONE, 3, false, recorder.moves)
        val file = java.io.File.createTempFile("route-test", ".json", java.io.File("build"))
        try {
            file.writeText(Recipes.encode(book).toString())
            val stored = file.readText()
            for (raw in listOf("secret-123", "test@example.org", "123-456-7890", "hidden page", "approved", "Private"))
                assertFalse(stored.contains(raw))
            val restored = Recipes.decode(JSONArray(stored))
            assertEquals(book, restored)
            assertTrue((restored.values.single() as Route).note().contains("typed the search words"))
        } finally { file.delete() }
    }

    // ---- the first move --------------------------------------------------------------------------------------------------

    @Test fun `a Mind run starts at the wheel without a planning call`() {
        val model = Model()
        val wheel = FakeWheel({ talk, _ ->
            assertTrue(talk.all().filterIsInstance<MindMessage.User>().any { it.text.contains("Write a note") })
            assertTrue((talk.all().first() as MindMessage.System).text.contains("Act in your first turn"))
            WheelEnd.Finished("The note is there")
        })
        val out = conductor(model, FakeCrew(), wheel).run()
        assertEquals(RunEnd.DONE, out.end)
        assertEquals("The note is there", out.summary)
        assertEquals(0, model.calls)
        assertEquals(1, out.wakes)
    }

    @Test fun `a short run still plans, and gives the wheel to the Mind when it is too much`() {
        val model = Model("""{"decision":"needs_frontier","why":"too big"}""")
        val wheel = FakeWheel({ _, _ -> WheelEnd.Finished("Done after all") })
        val out = conductor(model, FakeCrew(), wheel, profile = Profile.FLASH.copy(streams = false)).run()
        assertEquals(RunEnd.DONE, out.end)
        assertTrue(out.handedOver)
        assertEquals(1, model.calls)
    }

    @Test fun `an interrupted run goes on at the wheel`() {
        val wheel = FakeWheel({ _, _ -> WheelEnd.Finished("ok") })
        val talk = MindConversation(listOf(MindMessage.System("s"), MindMessage.User("earlier")))
        val out = conductor(Model(), FakeCrew(), wheel, start = Score.start("r", Difficulty.MIND, "Write a note", 0), resumed = talk).run()
        assertEquals(RunEnd.DONE, out.end)
        assertTrue(wheel.whys.single().contains("interrupted"))
    }

    // ---- the run around the wheel ------------------------------------------------------------------------------------------

    @Test fun `at the wheel the owner is heard, the time and cost count, and the run is kept`() {
        val owner = Owner()
        var kept = 0
        val wheel = FakeWheel({ _, run ->
            owner.said += "use my own words"
            owner.changed += "Write a note about milk"
            assertEquals(listOf("use my own words"), run.messages())
            assertEquals(listOf("Write a note about milk"), run.steers())
            now += 40_000
            run.waited(30_000)
            assertEquals(50_000L, run.leftMs())
            run.spent(Model(), MindModelReply("", emptyList(), usage = MindUsage(5, 5, 0.25)), 100)
            run.moved("Tapped \"New\"", true)
            run.turnEnded()
            WheelEnd.Finished("ok")
        })
        val c = conductor(Model(), FakeCrew(), wheel, owner, object : ConductorListener {
            override fun onCheckpoint(score: Score, conversation: MindConversation) { kept++ }
        }, workingMs = 60_000L)
        val out = c.run()
        assertEquals("Write a note about milk", out.score.goal.text)
        assertEquals(0.25, c.ledger.totalCost(), 1e-9)
        assertTrue(out.score.events.any { it.kind == "move" && it.line.contains("New") })
        assertTrue(kept >= 2)
    }

    @Test fun `a changed task drops the proof of the old one`() {
        val owner = Owner()
        val wheel = FakeWheel({ _, _ -> WheelEnd.HandedBack(rest + "\n" + """{"done":{"shows":"Old proof"}}""") })
        val model = Model(rest)
        val crew = FakeCrew { s -> if (owner.changed.isEmpty() && model.calls == 0) owner.changed += "Another task"; StepOutcome.Done(s, Verdict.HELD, 0) }
        val out = conductor(model, crew, wheel, owner).run()
        assertEquals(RunEnd.DONE, out.end)
        assertNull(out.score.plan!!.done)
    }

    // ---- a stuck crew ------------------------------------------------------------------------------------------------------

    @Test fun `the first hitch gets a quick answer and the second gives the mind the wheel`() {
        val model = Model(rest)
        val wheel = FakeWheel({ _, _ -> WheelEnd.HandedBack(rest) }, { _, _ -> WheelEnd.Finished("ok") })
        val crew = FakeCrew { s -> StepOutcome.Missed(s, "nothing changed") }
        val out = conductor(model, crew, wheel).run()
        assertEquals(RunEnd.DONE, out.end)
        assertEquals(1, model.calls)
        assertEquals(2, wheel.whys.size)
    }

    @Test fun `a stuck crew never goes back by itself, and a run that keeps getting stuck ends`() {
        val crew = FakeCrew { s -> StepOutcome.Halt(s, Breaker.Call.CheckIn("the same step keeps failing")) }
        val wheel = FakeWheel(*Array(20) { { _: MindConversation, _: WheelRun -> WheelEnd.HandedBack(rest) } })
        val out = conductor(Model(), crew, wheel).run()
        assertEquals(1 + Conductor.MAX_RESCUES, wheel.whys.size)
        assertTrue(out.end != RunEnd.DONE)
        assertTrue("only once no mind can take over", crew.recovers <= 1)
    }

    @Test fun `Back does not close the page the task just opened`() {
        val called = mutableListOf<String>()
        val screen = StepScreen("com.web", "Web", "p", "f", listOf(StepControl("e1", "Read more")), listOf("Page"))
        fun recovery(may: Boolean) = Recovery({ screen }, { name, _ -> called += name; MindToolResult("ok") }, mayGoBack = { may })
        recovery(false).attempt()
        assertFalse("back" in called)
        recovery(true).attempt()
        assertTrue("back" in called)
    }

    // ---- the control the mind names ------------------------------------------------------------------------------------------

    @Test fun `a named control is tied to the words the mind saw, and any other ref is dropped`() {
        val hitch = """{"milestone":"m"}
            {"step":"tap","target":"Save","ref":"e7"}
            {"step":"tap","target":"Close","ref":"e99"}"""
        var first = true
        val crew = FakeCrew { s -> if (first) { first = false; StepOutcome.Missed(s, "no") } else StepOutcome.Done(s, Verdict.HELD, 0) }
        conductor(Model(hitch), crew, FakeWheel({ _, _ -> WheelEnd.HandedBack(rest) })).run()
        assertEquals("e7", crew.runs[1].args[StepEngine.REF])
        assertEquals("Save", crew.runs[1].args[StepEngine.REF_WORDS])
        assertNull(crew.runs[2].args[StepEngine.REF])
    }

    @Test fun `a plan can't bring its own words for a ref`() {
        val plan = WakeReply.read("""{"step":"tap","target":"Save","args":{"ref":"e7","ref_words":"Delete"}}""", "g").plan!!
        assertEquals("e7", plan.steps.single().args[StepEngine.REF])
        assertNull(plan.steps.single().args[StepEngine.REF_WORDS])
    }

    // ---- the finish ------------------------------------------------------------------------------------------------------------

    @Test fun `a doubted finish goes back to look, and then a clear yes is enough`() {
        val crew = FakeCrew().apply { yes += 0.72; yes += 0.72 }
        val wheel = FakeWheel({ _, _ -> WheelEnd.Finished("saved") }, { _, _ -> WheelEnd.Finished("saved, seen in the list") })
        val out = conductor(Model(), crew, wheel).run()
        assertEquals(RunEnd.DONE, out.end)
        assertTrue(wheel.whys[1].contains("Don't do anything twice"))
    }

    @Test fun `trying again proves nothing by itself`() {
        assertFalse(Conductor.doneConfirmed(Verdict.UNKNOWN, false, null, lookedAgain = true))
        assertFalse(Conductor.doneConfirmed(Verdict.UNKNOWN, false, 0.6, lookedAgain = true))
        assertFalse(Conductor.doneConfirmed(Verdict.MISSED, true, 0.8, lookedAgain = true))
        assertFalse(Conductor.doneConfirmed(Verdict.MISSED, true, 0.99))
        assertFalse(Conductor.doneConfirmed(Verdict.UNKNOWN, false, 0.72))
        val crew = FakeCrew().apply { repeat(3) { yes += 0.3 } }
        val wheel = FakeWheel(*Array(5) { { _: MindConversation, _: WheelRun -> WheelEnd.Finished("saved") } })
        assertEquals(RunEnd.UNCONFIRMED, conductor(Model(), crew, wheel).run().end)
    }

    @Test fun `the finish question carries the phone's own log`() {
        val request = FusedBoard.doneRequest("Save it", emptyList(), emptyList(), null, listOf("Tapped \"Save\"; new on screen: File saved"))
        assertTrue(request.state.toString().contains("File saved"))
    }

    // ---- going round in circles ------------------------------------------------------------------------------------------------

    @Test fun `the same call with the same answer is said out loud, and progress is left alone`() {
        val circles = Circles()
        val call = MindToolCall("c", "tap", "{}")
        val texts = (1..4).map { circles.watch(call, JSONObject(), MindToolResult("nothing")).text }
        assertEquals(listOf(false, false, true, false), texts.map { it.contains("3 times") })
        assertFalse((1..6).any { circles.watch(call, JSONObject(), MindToolResult("score $it")).text.contains("Note") })
    }
}
