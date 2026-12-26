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
        val told = mutableListOf<String?>()
        override fun telling(answer: String?) { told += answer }
        var answer: String? = null
        var old = false
        var moves = 0
        override fun finalAnswer() = answer
        override fun answerIsOld() = old
        override fun movesDone() = moves
        var ran = 0L
        override fun running(ms: Long) { ran = ms }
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

    @Test fun `the route book keeps neither the request nor what was typed`() {
        val page = routePage("Cedar Trail", "Directions")
        val recorder = RouteRecorder({ page }, { "Maps" })
        val talk = MindConversation(listOf(MindMessage.Assistant("", listOf(
            MindToolCall("c", "type_text", JSONObject().put("text", "cedar  trail ").toString())))))
        recorder.beginTurn()
        recorder.moved("tap", "Tapped e1 \"Cedar Trail\"", true)
        recorder.moved("tap", "Tapped e2 \"Directions\"", true)
        val score = Score("r", Difficulty.MIND, listOf(GoalVersion(1, "Search for cedar trail", 0, true))).event("wheel", "x", 1)
        val book = Recipes.after(emptyMap(), score, RunEnd.DONE, 1, false, recorder.forBook(talk))
        val file = Recipes.encode(book).toString()
        assertEquals(file, false, file.contains("cedar", ignoreCase = true))
        assertEquals("Directions", (Recipes.decode(JSONArray(file)).getValue(Recipes.routeKey("search for the cedar trail")) as Route).moves.single().name)
        // A file from an earlier build loses the words the first time it is read, and is still found.
        val old = JSONArray(file).also { it.getJSONObject(0).put("key", "search cedar trail") }
        assertEquals(book, Recipes.decode(old))
        assertEquals("a missed route is dropped", emptyMap<String, BookEntry>(), Recipes.after(book, score, RunEnd.UNCONFIRMED, 2, true, emptyList()))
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
            wheelFirst = true, recorder = recorder).run()
        assertEquals(RunEnd.DONE, first.end)
        val book = Recipes.after(emptyMap(), first.score, first.end, 1, false, recorder.moves)
        val route = Recipes.decode(Recipes.encode(book)).getValue(Recipes.routeKey("Write a note")) as Route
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
        val record = com.cyclone.mobile.mind.modes.RunRecord.build(1, recipe = true, route = true)
        assertTrue(record.getBoolean("recipe"))
        assertTrue("numbers and yes or no only: the PC refuses any other text", record.getBoolean("route"))
    }

    @Test fun `a run hands every step to the known ways and what the owner did ends them`() {
        val home = routePage("Notes", "Mail", "Maps")
        val list = routePage("New", "Sort by", "Archive")
        val note = routePage("Title", "Bold", "Colour")
        fun ran(asks: Boolean, says: Boolean = false, steers: Boolean = false): WayRecorder {
            var page = home
            val book = com.cyclone.mobile.mind.MindRefBook()
            val ways = WayRecorder({ page }, { book.bind(page) }, { "Notes" }, { false })
            val owner = Owner()
            val wheel = FakeWheel({ talk, run ->
                fun turn(name: String, args: JSONObject, brief: String, to: AgentPageCard) {
                    run.spent(Model(), MindModelReply("", emptyList()), 1)
                    // The model reads two results in one turn by their own ids.
                    talk.add(MindMessage.Assistant("", listOf(MindToolCall("other-$name", "screen_read", "{}"), MindToolCall("id-$name", name, args.toString()))))
                    page = to
                    talk.add(MindMessage.Tool("id-$name", name, brief, brief))
                    run.moved(brief, true)
                }
                turn("open_app", JSONObject().put("app", "Notes"), "Opened Notes. The screen changed.", list)
                if (says) { owner.said += "a word"; run.messages() }
                if (steers) { owner.changed += "Read mail"; run.steers() }
                if (asks) run.asked()
                turn("tap", JSONObject().put("ref", "e1"), "Tapped e1 \"New\". The screen changed.", note)
                WheelEnd.Finished("ok")
            })
            Conductor("a", "Write a note", Profile.MIND, FakeCrew(), { Model() }, owner, wheel, wheelFirst = true, ways = ways).run()
            return ways
        }
        val whole = ran(asks = false)
        assertEquals(listOf(WayDo.OPEN_APP, WayDo.TAP), whole.way()!!.steps.map { it.act })
        assertEquals(WayNames.sign("New"), whole.way()!!.steps.last().name)
        for ((ways, why) in listOf(ran(true) to "the owner was asked", ran(false, says = true) to "the owner said something",
            ran(false, steers = true) to "the task changed")) {
            assertEquals(listOf(WayDo.OPEN_APP), ways.way()!!.steps.map { it.act })
            assertEquals(why, ways.ended)
        }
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

    @Test fun `the finish question carries what the owner will be told, as a claim`() {
        val request = FusedBoard.doneRequest("Save it and tell me its name", emptyList(), emptyList(), null, listOf("Tapped \"Save\""), "Saved as  note 7")
        val text = request.state.toString()
        assertTrue(text.contains("Saved as note 7"))
        assertTrue("never offered as proof", text.contains("a claim and not proof") && request.questions.toString().contains("prove nothing by themselves"))
        // What the owner changed on the way is part of what is judged, with the last word last.
        val steered = FusedBoard.doneRequest("Tell me four years", emptyList(), emptyList(), null, listOf("Opened a page"), "1932, 1996, 1997",
            changes = listOf("Skip the last one", "Dutch, please")).state.toString()
        assertTrue(steered.indexOf("Tell me four years") < steered.indexOf("Skip the last one") && steered.indexOf("Skip the last one") < steered.indexOf("Dutch, please"))
        assertTrue("The goal is what is left after these" in steered)
        assertFalse("Changed by the owner" in FusedBoard.doneRequest("Save it", emptyList(), emptyList(), null).state.toString())
        val silent = FusedBoard.doneRequest("Save it", emptyList(), emptyList(), null)
        assertFalse(silent.state.toString().contains("will be told") || silent.questions.toString().contains("will be told"))
    }

    @Test fun `what a goal forbids is judged by what was shown, apart from the result`() {
        fun reply(done: Double?, broken: Double?) = com.cyclone.mobile.decisions.DReply(buildMap {
            done?.let { put("done", com.cyclone.mobile.decisions.DAnswer.Noul(it)) }
            broken?.let { put("broken", com.cyclone.mobile.decisions.DAnswer.Noul(it)) }
        })
        val questions = FusedBoard.doneRequest("Save one, don't sign in", emptyList(), emptyList(), null, listOf("Tapped \"Save\"")).questions
        assertEquals(setOf("done", "broken"), questions.keys)
        assertEquals(0.9, FusedBoard.doneRead(listOf(reply(0.9, 0.05)))!!, 1e-9)
        assertEquals("a second copy was made", 0.1, FusedBoard.doneRead(listOf(reply(0.95, 0.9)))!!, 1e-9)
        assertEquals("the careful one counts", 0.4, FusedBoard.doneRead(listOf(reply(0.95, 0.05), reply(0.4, 0.05)))!!, 1e-9)
        assertEquals("half an answer is none", null, FusedBoard.doneRead(listOf(reply(0.99, null), reply(null, 0.0))))
    }

    @Test fun `an answer from before the last moves is asked for again, not reported`() {
        val crew = FakeCrew().apply { answer = "the score is 12"; old = true }
        val wheel = FakeWheel({ _, _ -> WheelEnd.HandedBack(rest) }, { _, _ -> crew.old = false; WheelEnd.Finished("the score is 40") })
        val out = conductor(Model(), crew, wheel).run()
        assertEquals("the score is 40", out.summary)
        assertEquals(Conductor.OLD_ANSWER, wheel.whys.last())
        // An answer nothing happened after is still the answer.
        val fresh = FakeCrew().apply { answer = "the score is 12" }
        assertEquals("the score is 12", conductor(Model(), fresh, FakeWheel({ _, _ -> WheelEnd.HandedBack(rest) })).run().summary)
    }

    @Test fun `doubt about an early finish doesn't end a run that went back to work`() {
        fun run(work: Int): RunEnd {
            val crew = FakeCrew().apply { repeat(3) { yes += 0.1 }; yes += 0.95 }
            return conductor(Model(), crew, FakeWheel(*Array(6) { { _: MindConversation, _: WheelRun -> crew.moves += work; WheelEnd.Finished("so far") } })).run().end
        }
        assertEquals(RunEnd.DONE, run(Conductor.WORKED_ON))
        assertEquals("finishing again without doing anything proves nothing", RunEnd.UNCONFIRMED, run(0))
        val never = FakeCrew().apply { repeat(40) { yes += 0.1 } }
        assertEquals("and it is not endless", RunEnd.UNCONFIRMED, conductor(Model(), never,
            FakeWheel(*Array(40) { { _: MindConversation, _: WheelRun -> never.moves += 50; WheelEnd.Finished("so far") } })).run().end)
    }

    @Test fun `the wheel and the finish check know how long the task has been going`() {
        val crew = FakeCrew()
        val wheel = FakeWheel({ _, run -> now += 13 * 60_000L; assertEquals(13 * 60_000L, run.sinceStartMs()); WheelEnd.Finished("ok") })
        conductor(Model(), crew, wheel).run()
        assertEquals(13 * 60_000L, crew.ran)
        fun asked(ms: Long) = FusedBoard.doneRequest("Play for 20 minutes", emptyList(), emptyList(), null, ranMs = ms).state.toString()
        assertTrue(asked(796_000).contains("13 min 16 s"))
        assertFalse(asked(20_000).contains("phone's clock"))
    }

    @Test fun `every finish check hears the answer of that finish`() {
        val crew = FakeCrew().apply { yes += 0.3; yes += 0.95 }
        val wheel = FakeWheel({ _, _ -> WheelEnd.Finished("the score is 12") }, { _, _ -> WheelEnd.Finished("the score is 16") })
        assertEquals(RunEnd.DONE, conductor(Model(), crew, wheel).run().end)
        assertEquals(listOf<String?>("the score is 12", "the score is 16"), crew.told)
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
