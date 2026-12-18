package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.MindModel
import com.cyclone.mobile.mind.MindModelReply
import com.cyclone.mobile.mind.MindModelRequest
import com.cyclone.mobile.mind.MindToolCall
import com.cyclone.mobile.mind.MindToolResult
import com.cyclone.mobile.mind.MindToolSpec
import com.cyclone.mobile.mind.MindToolbox
import com.cyclone.mobile.runtime.session.ObservationIdentity
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Exercise the real planned driver with passive eyes and a counted, local, non-phone toolbox. No API or device. */
class Driver84Test {
    private enum class Fault { NORMAL, LATE, TRANSIENT, ABSENT, DUPLICATE, CHANGED, DENIED, STALE, SWITCHED, LOST_SENSOR, CANCELLED, REVOKED, WRONG_BACK }
    private class Rig(val fault: Fault) : MindToolbox {
        var t = 5000L
        var cursor = 0L
        var scene = "source"
        var issued = 0
        var movedBack = false
        var reads = 0
        var writes = 0
        var active = true
        var extra = 0L
        var visualReads = 0
        val called = mutableListOf<String>()
        val log = mutableListOf<String>()
        val breaker = Breaker()
        val eyes = StepEyes { image ->
            if (image) visualReads++
            t += extra
            val g = ++cursor
            val backBefore = movedBack && issued == 1
            if (issued > 0 && !backBefore && scene != "finished") {
                val n = ++reads
                when {
                    movedBack && issued == 2 -> scene = "menu"
                    fault == Fault.LOST_SENSOR -> throw IllegalStateException("test sensor")
                    fault == Fault.NORMAL || fault == Fault.DUPLICATE || fault == Fault.STALE || fault == Fault.SWITCHED -> scene = "menu"
                    fault == Fault.CHANGED -> scene = "other"
                    fault == Fault.LATE && n >= 2 -> scene = "menu"
                    fault == Fault.TRANSIENT && n == 1 -> return@StepEyes null
                    fault == Fault.TRANSIENT -> scene = "menu"
                }
            }
            val reveal = StepControl("e1", "More options", "button", driverKey = if (backBefore) "copy" else "original", nativeWitness = true)
            val menu = StepControl("e2", "Download file", "button", driverKey = "native:menu:save", nativeWitness = true)
            StepScreen("test.desks", pageKey = scene, fingerprint = scene, identity = scene,
                controls = when (scene) {
                    "source", "elsewhere" -> listOf(reveal)
                    "menu" -> if (fault == Fault.DUPLICATE) listOf(menu, menu.copy(ref = "e3", driverKey = "duplicate"))
                              else listOf(menu)
                    else -> emptyList()
                },
                texts = if (scene == "finished") listOf("Draft exported") else listOf("Verified workspace"),
                observation = ObservationIdentity("frame-$g", if (fault == Fault.STALE && issued > 0) 1 else g,
                    if (fault == Fault.SWITCHED && issued > 0) "other" else "session", 0, t, t, t,
                    profileId = 0, windowSignature = "window-$scene", width = 1080, height = 2200, rotation = 0,
                    captureClock = "uptimeMillis"))
        }
        override fun specs(): List<MindToolSpec> = emptyList()
        override fun execute(call: MindToolCall, arguments: JSONObject): MindToolResult {
            val ref = arguments.optString("ref")
            called += "${call.name}:$ref"
            t += 41
            return when {
                call.name == "back" -> {
                    movedBack = true
                    if (fault != Fault.WRONG_BACK) scene = "elsewhere"
                    MindToolResult("Sent Back", screenProof = "another panel")
                }
                ref == "e1" -> {
                    issued++
                    if (fault == Fault.DENIED) MindToolResult.error("policy denied")
                    else {
                        if (fault == Fault.CANCELLED || fault == Fault.REVOKED) active = false
                        MindToolResult("The gesture was sent", changedScreen = true, screenProof = "not enough")
                    }
                }
                ref == "e2" -> { writes++; scene = "finished"; MindToolResult("sent") }
                else -> throw AssertionError(call.name)
            }
        }
        fun engine() = StepEngine(eyes, { _, _ -> emptyList() }, this, breaker,
            record = { kind, line -> log += "$kind:$line" }, now = { t }, driverActive = { active }, settlePause = { t += 25 })
        fun crew() = EngineCrew(eyes, { _, _ -> emptyList() }, { emptyList() }, this, breaker,
            now = { t }, driverActive = { active }, settlePause = { t += 25 })
    }
    private val go = Step("x", "tap", "More options", expect = Expect.Control("Download file"))
    private val save = Step("write", "tap", "Download file", expect = Expect.Shows("Draft exported"))
    private val back = Step("safe-read-route", "back", expect = Expect.Changed)
    private fun score() = Score.start("r", Difficulty.MIND, "Export one local draft", 1)
    private val firstPlan = """
        {"milestone":"Open the draft actions"}
        {"step":"tap","target":"More options","expect":{"control":"Download file"}}
        {"step":"tap","target":"Download file","expect":{"shows":"Draft exported"}}
        {"done":{"shows":"Draft exported"}}
    """.trimIndent()
    private val alternate = """
        {"decision":"replan","why":"use the copy"}
        {"milestone":"From the alternate draft view"}
        {"step":"back","expect":{"changed":true}}
        {"step":"tap","target":"More options","expect":{"control":"Download file"}}
        {"step":"tap","target":"Download file","expect":{"shows":"Draft exported"}}
    """.trimIndent()

    private fun normal(r: Rig, profile: Profile, vararg answers: String): Pair<ConductorOutcome, Int> {
        val q = ArrayDeque(answers.toList())
        var calls = 0
        val model = object : MindModel {
            override val id = "test-driver-local"
            override val label = id
            override val vision = false
            override fun complete(request: MindModelRequest): MindModelReply {
                calls++
                return MindModelReply(q.removeFirstOrNull() ?: """{"decision":"give_up","summary":"ran out"}""", emptyList())
            }
        }
        val owner = object : OwnerLine {
            override fun cancelled() = r.fault == Fault.CANCELLED && !r.active
            override fun checkIn(reason: String) = CheckIn.Stop
            override fun ask(question: String, choices: List<String>): String? = null
        }
        return Conductor("run", "Export one local draft", profile, r.crew(), { model }, owner, breaker = r.breaker,
            clock = { r.t }, sleep = { r.t += it }, glanceRunner = { it() }).run() to calls
    }

    @Test fun delayedRealControlAllowsExactlyOneDependentActionInBothDefaultProfiles() {
        for (profile in listOf(Profile.MIND, Profile.FLASH)) {
            val r = Rig(Fault.LATE)
            val (run, calls) = normal(r, profile, firstPlan)
            assertEquals(run.summary, RunEnd.DONE, run.end)
            assertEquals(listOf("tap:e1", "tap:e2"), r.called)
            assertEquals(1, r.writes)
            assertEquals(1, calls) // no extra model turn to handle a short UI delay
            assertTrue(run.score.events.any { it.line.contains("Reveal independently confirmed") })
        }
    }

    @Test fun oneMissedObservationCanRecoverWithoutAnotherTap() {
        val r = Rig(Fault.TRANSIENT)
        val (run, calls) = normal(r, Profile.MIND, firstPlan)
        assertEquals(run.summary, RunEnd.DONE, run.end)
        assertEquals(listOf("tap:e1", "tap:e2"), r.called)
        assertEquals(1, calls)
        assertEquals(1, r.writes)
    }

    @Test fun absentThenDifferentReadOnlyRouteStillFinishes() {
        val r = Rig(Fault.ABSENT)
        val (run, calls) = normal(r, Profile.MIND, firstPlan, alternate)
        assertEquals(run.summary, RunEnd.DONE, run.end)
        assertEquals(listOf("tap:e1", "back:", "tap:e1", "tap:e2"), r.called)
        assertEquals(2, calls)
        assertEquals(1, r.writes)
        assertTrue(run.score.events.any { it.line.contains("Read-only alternate verified") })
    }

    @Test fun noFalseCompletionAfterNoEffectAndNoRepeatingSameRoute() {
        for (reply in listOf("""{"decision":"finish","summary":"exported"}""", firstPlan)) {
            val r = Rig(Fault.ABSENT)
            val (run, calls) = normal(r, Profile.MIND, firstPlan, reply)
            assertEquals(RunEnd.UNCONFIRMED, run.end)
            assertEquals(listOf("tap:e1"), r.called)
            assertEquals(0, r.writes)
            assertEquals(2, calls)
        }
    }

    @Test fun noExtraActionForUnknownChangedStaleDuplicateOrCrossSessionProof() {
        for (fault in listOf(Fault.DUPLICATE, Fault.CHANGED, Fault.DENIED, Fault.STALE, Fault.SWITCHED, Fault.LOST_SENSOR, Fault.REVOKED)) {
            val r = Rig(fault)
            val (run, calls) = normal(r, Profile.MIND, firstPlan, alternate)
            assertEquals(fault.name, RunEnd.UNCONFIRMED, run.end)
            assertEquals(fault.name, listOf("tap:e1"), r.called)
            assertEquals(fault.name, 1, calls)
            assertFalse(run.score.events.any { it.line.contains("independently confirmed") })
        }
    }

    @Test fun cancellationAndRevocationDoNotEvenReadOrRepeatThePendingStep() {
        for (fault in listOf(Fault.CANCELLED, Fault.REVOKED, Fault.DENIED)) {
            val r = Rig(fault)
            val (run, _) = normal(r, Profile.MIND, firstPlan)
            assertEquals(if (fault == Fault.CANCELLED) RunEnd.CANCELLED else RunEnd.UNCONFIRMED, run.end)
            assertEquals(0, r.reads)
            assertEquals(listOf("tap:e1"), r.called)
        }
    }

    @Test fun wrongBackNeverOpensTheWriteGate() {
        val r = Rig(Fault.WRONG_BACK)
        val (run, _) = normal(r, Profile.MIND, firstPlan, alternate)
        assertEquals(RunEnd.UNCONFIRMED, run.end)
        assertEquals(listOf("tap:e1", "back:"), r.called)
        assertEquals(0, r.writes)
    }

    @Test fun noApprovalOrMutationFromMenuChecks() {
        val r = Rig(Fault.NORMAL)
        val e = r.engine()
        val held = e.run(go, score()) as StepOutcome.Done
        assertEquals(Verdict.HELD, held.verdict)
        val barrier = e.run(save.copy(risk = Risk.GATED), score())
        assertTrue(barrier is StepOutcome.AtBarrier)
        assertEquals(listOf("tap:e1"), r.called)
        assertEquals(0, r.writes)
    }

    @Test fun missingMenuCannotArmABarrierAndCannotUseAnOtherTask() {
        val r = Rig(Fault.ABSENT)
        val e = r.engine()
        assertTrue((e.run(go, score()) as StepOutcome.UnconfirmedReveal).mayReplan)
        assertTrue(e.actAt(StepOutcome.AtBarrier(save.copy(risk = Risk.GATED), "e2", "Download file"), score()) is StepOutcome.UnconfirmedReveal)
        assertTrue(e.run(back, score().steer("different goal", r.t)) is StepOutcome.UnconfirmedReveal)
        assertEquals(listOf("tap:e1"), r.called)
    }
}
