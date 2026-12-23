package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.MindToolCall
import com.cyclone.mobile.mind.MindToolResult
import com.cyclone.mobile.mind.MindToolbox
import com.cyclone.mobile.mind.modes.InstantGrammar
import org.json.JSONObject

/** The phone as the crew reads it. */
fun interface StepEyes { fun look(image: Boolean): StepScreen? }

/** The fused call, answered by every usable decision provider (one reading each). Empty: no answer. */
fun interface StepBoard { fun ask(request: FusedBoard.Request, ask: FusedBoard.Ask): List<FusedBoard.Reading> }

/** What happened to a step, for the run's conductor to act on. */
sealed interface StepOutcome {
    /** The step ran. [verdict] is code's check of its postcondition (UNKNOWN: the next fused call verifies it). */
    data class Done(val step: Step, val verdict: Verdict, val rung: Int, val divergence: Int = 0) : StepOutcome
    /** A branch condition held: skip this step, end the plan, or move to the next milestone. */
    data class Branched(val step: Step, val action: Branch.BranchAction, val condition: String) : StepOutcome
    /** The step ran but its postcondition clearly didn't hold. */
    data class Missed(val step: Step, val reason: String) : StepOutcome
    /** The previous step's postcondition turned out false (seen by VERIFY on this screen). */
    data class PreviousMissed(val step: Step, val expect: Expect) : StepOutcome
    /** Dispatch is not evidence that the planned menu opened. A different safe route may still be available. */
    data class UnconfirmedReveal(val step: Step, val mayReplan: Boolean) : StepOutcome
    /** Login, permission, error, paywall or a dialog that won't go. */
    data class Blocked(val step: Step, val kind: String) : StepOutcome
    /** A mind is needed: [trigger] is a stable word for the breaker, [reason] the line for the briefing. */
    data class NeedsMind(val step: Step, val trigger: String, val reason: String) : StepOutcome
    /** A standing order fired: wake the mind before going on. */
    data class OrderFired(val step: Step, val orderId: String) : StepOutcome
    /** The next move isn't easy to undo: the conductor decides whether to review first, then calls [StepEngine.actAt]. */
    data class AtBarrier(val step: Step, val ref: String?, val label: String?) : StepOutcome
    /** The breaker stopped the run or asks the owner. */
    data class Halt(val step: Step, val call: Breaker.Call) : StepOutcome
}

/**
 * Plan 69 §4.1: one step on the ladder.
 *
 * - **Rung 0, code:** direct actions (open an app, a link, settings, back, home, wait, typed tools) and targets that
 *   match exactly one control by label. No model call.
 * - **Rung 1, the fused call** (JEV ∥ OpenAI Decisions), with the careful-side rules of [FusedBoard.combine].
 * - **Alpha 143 (plan 72): two that decide, one that proves.** The screenshot goes into the first call (OpenAI
 *   Decisions sees it, JEV reads the text), so there is no second "now with the image" round: a movement makes at most
 *   two deciding calls, and its proof rides in the next movement's call (or the DONE check at the end).
 * - Anything still unsure goes to the run's mind ([StepOutcome.NeedsMind]).
 * - Every proven tap is remembered for its app ([memory]), and the run's last moves ride in each call.
 *
 * Every action goes through [hands] (the Mind's own toolbox), so every gate, approval and the vault stay exactly where
 * they are. Code decides risk ([com.cyclone.mobile.mind.pilot.Pilot.irreversible]); a decision model can only raise
 * care. Pure apart from what [eyes], [board] and [hands] do.
 */
class StepEngine(
    private val eyes: StepEyes,
    private val board: StepBoard,
    private val hands: MindToolbox,
    private val breaker: Breaker = Breaker(),
    private val settings: SettingReader? = null,
    private val record: (kind: String, line: String) -> Unit = { _, _ -> },
    private val memory: MoveMemory? = null,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val driverActive: () -> Boolean = { !Thread.currentThread().isInterrupted },
    private val settlePause: () -> Unit = { Thread.sleep(65) },
) {
    private val driver = Driver84(now, driverActive, settlePause)
    fun revealUnresolved(): Boolean = driver.unresolved()
    /** Plan 75 (alpha 145): how this run's moves were decided and where their time went, for the run record. */
    @Volatile var stats = com.cyclone.mobile.mind.modes.RunRecord.Moves()
        private set

    private fun <T> read(block: () -> T): T {
        val from = now()
        try { return block() } finally { val ms = now() - from; stats = stats.copy(reads = stats.reads + 1, readMs = stats.readMs + ms) }
    }

    /**
     * A capture that changes under the read (OBSERVATION_CHANGED_DURING_CAPTURE) comes back empty. Read again, a bounded
     * number of times, before the step hands the run to the mind as unreadable. A read never acts.
     */
    private fun lookSettled(): StepScreen? {
        repeat(SCREEN_READS - 1) { read { eyes.look(false) }?.let { return it } }
        return read { eyes.look(false) }
    }

    /** The run's last moves and whether each was proven, for the fused call (plan 72). */
    private val moves = ArrayDeque<String>()

    /** How many deciding calls (fused-board asks) this engine has made; each ask is one call per model. */
    var asks = 0
        private set
    /** The last step's postcondition when code couldn't settle it; the next fused call asks it as VERIFY. */
    var pendingVerify: Pair<Step, Expect>? = null
        private set
    private var calls = 0

    fun run(step: Step, score: Score): StepOutcome = run(step, score, popups = 0)

    private fun run(step: Step, score: Score, popups: Int): StepOutcome {
        val screen = takeObserved() ?: lookSettled() ?: return if (driver.unresolved()) StepOutcome.UnconfirmedReveal(step, false)
            else StepOutcome.NeedsMind(step, "unreadable", "The screen could not be read")
        if (driver.unresolved()) return verifyAlternate(step, score, screen)
        if (screen.sensitive) return StepOutcome.NeedsMind(step, "sensitive", "A sensitive screen (password, code or a banking app): the crew stays off it")

        // Rung 0: direct actions need no screen decision.
        ToolSteps.direct(step, score)?.let { call ->
            return when (call) {
                is ToolSteps.Call.Missing -> StepOutcome.NeedsMind(step, "missing_fact", "The step needs ${call.what}, which hasn't been found")
                is ToolSteps.Call.Ready ->
                    if (call.name in ToolSteps.BARRIER_TOOLS || step.risk != Risk.UNDOABLE) StepOutcome.AtBarrier(step, null, call.name)
                    else act(step, call.name, call.args, screen, score, rung = 0, label = null)
            }
        }

        // Driver 9.3: the mind looked at this screen and named the control itself. Asking smaller models whether it was right
        // costs a call and answers nothing; risk, barrier and approval all still follow in actOnRef.
        named(step, screen)?.let { control ->
            if (step.action !in TRIPWIRE_ACTIONS || step.action == "type_text") {
                pendingVerify = null
                return if (riskOf(step, control.label) == Risk.UNDOABLE) actOnRef(step, control, screen, score, rung = 0)
                else StepOutcome.AtBarrier(step, control.ref, control.label)
            }
        }

        // Rung 0: a target that matches exactly one control (typing always goes past the tripwire questions).
        codeTarget(step, screen)?.let { control ->
            val risk = riskOf(step, control.label)
            // Shadow (alpha 155): the general effect rule runs beside the current gate and only records its verdict.
            EffectGate.decide(step, control, screen).let { shadow ->
                record("gate-shadow", "${control.label} effect=${shadow.effect} allowed=${shadow.allowed} current=$risk | ${shadow.reason}")
            }
            if (pendingVerify == null && step.branches.isEmpty() && step.action !in TRIPWIRE_ACTIONS) {
                return if (risk == Risk.UNDOABLE) actOnRef(step, control, screen, score, rung = 0)
                else StepOutcome.AtBarrier(step, control.ref, control.label)
            }
        }

        // Rung 1: one fused call per model, with the screenshot for the model that sees (plan 72). The screen is read
        // again with the image, and the decision is made on that reading, so refs and image match.
        val tripwire = step.risk != Risk.UNDOABLE || step.action in TRIPWIRE_ACTIONS
        val fresh = runCatching { read { eyes.look(true) } }.getOrNull()
        if (fresh?.sensitive == true) return StepOutcome.NeedsMind(step, "sensitive", "A sensitive screen (password, code or a banking app): the crew stays off it")
        val seen = fresh ?: screen
        val image = seen.imageDataUrl != null
        val reading = ask(step, seen, score, tripwire, image = image)
        val r = reading ?: return StepOutcome.NeedsMind(step, "no_answer", "The decision models gave no usable answer")
        return decide(step, r, seen, score, if (image) 2 else 1, tripwire, popups)
    }

    /** After a review at a barrier: carry out the move the step stopped at. */
    fun actAt(barrier: StepOutcome.AtBarrier, score: Score): StepOutcome {
        if (driver.unresolved()) return StepOutcome.UnconfirmedReveal(barrier.step, false)
        val screen = lookSettled() ?: return StepOutcome.NeedsMind(barrier.step, "unreadable", "The screen could not be read")
        if (barrier.ref == null) {
            return when (val call = ToolSteps.direct(barrier.step, score)) {
                is ToolSteps.Call.Ready -> act(barrier.step, call.name, call.args, screen, score, rung = 0, label = null)
                is ToolSteps.Call.Missing -> StepOutcome.NeedsMind(barrier.step, "missing_fact", "The step needs ${call.what}, which hasn't been found")
                null -> StepOutcome.NeedsMind(barrier.step, "stale", "The step has nothing to act on")
            }
        }
        val control = barrier.ref.let { ref -> screen.controls.firstOrNull { it.ref == ref } }
            ?: return StepOutcome.NeedsMind(barrier.step, "stale", "The control the step stopped at is gone")
        return actOnRef(barrier.step, control, screen, score, rung = 1, gated = true)
    }

    // ---- deciding ---------------------------------------------------------------------------------------------------

    private fun decide(step: Step, said: FusedBoard.Reading, screen: StepScreen, score: Score, rung: Int, tripwire: Boolean, popups: Int): StepOutcome {
        // Driver 9.3: every reader named the same control whichever way the options were laid out, and only the question about
        // that control alone was in doubt. A press that can be taken back is tried then: what it does tells more than a doubt.
        val r = if (step.risk == Risk.UNDOABLE && !tripwire && said.doubt != null && said.leaning != null && said.leaningSure >= FusedBoard.ACT_SURE &&
            screen.controls.any { it.ref == said.leaning && riskOf(step, it.label) == Risk.UNDOABLE })
            said.copy(next = said.leaning, nextSure = said.leaningSure, doubt = null).also { record("advice", "Went on although ${said.doubt}") } else said
        // A page may look different from what the plan pictured. That is no reason to stop when every reader names the same
        // control for this step, surely and without a doubt, and its press can be taken back: what it does is checked after.
        val knowsTheWay = step.risk == Risk.UNDOABLE && !tripwire && r.doubt == null && r.nextSure >= FusedBoard.ACT_SURE &&
            screen.controls.any { it.ref == r.next }
        // What the last step should have done comes first: a false postcondition is a surprise for the mind.
        pendingVerify?.let { (prev, expect) ->
            val held = r.verified
            if (held != null) {
                pendingVerify = null
                if (held < FusedBoard.YES) {
                    // The next control is there and clear, so the step before it did bring the run here.
                    if (!knowsTheWay || held < 1 - FusedBoard.SURE) return StepOutcome.PreviousMissed(prev, expect)
                    record("advice", "Went on although ${ExpectCheck.describe(expect).take(120)} was doubted: the next control is there")
                }
            }
        }
        // Something over part of the page is only in the way when it covers what this step needs.
        r.blockedBy?.takeIf { it != "none" }?.let { kind ->
            if (kind != "dialog") return StepOutcome.Blocked(step, kind)
            if (!goesOnBeside(step, r, screen, kind)) { raised += raisedKey(step, screen, kind); return StepOutcome.Blocked(step, kind) }
        }
        r.popup?.takeIf { it != "none" && !(it in BESIDE && goesOnBeside(step, r, screen, it)) }?.let { kind ->
            val dismiss = r.popupDismiss
            val allowed = kind in AUTO_DISMISS || score.orders.any { it.kind == StandingOrder.Kind.DISMISS_POPUPS }
            if (dismiss != null && allowed && popups < MAX_POPUPS_PER_STEP) {
                screen.controls.firstOrNull { it.ref == dismiss }?.let { c ->
                    if (!com.cyclone.mobile.mind.pilot.Pilot.irreversible(c.label)) {
                        record("popup", "Closed a ${kind.replace('_', ' ')} (\"${c.label}\")")
                        hands.execute(MindToolCall(id(), "tap", JSONObject().put("ref", c.ref).toString()), JSONObject().put("ref", c.ref))
                        return run(step, score, popups + 1)
                    }
                }
            }
            raised += raisedKey(step, screen, kind)
            return StepOutcome.NeedsMind(step, "popup", "An interruption (${kind.replace('_', ' ')}) is covering the app")
        }
        r.ordersFired.firstOrNull()?.let { return StepOutcome.OrderFired(step, it) }
        r.branchesFired.minOrNull()?.let { i -> step.branches.getOrNull(i)?.let { b -> return StepOutcome.Branched(step, b.then, b.condition) } }
        if ((r.surprise ?: 0.0) >= FusedBoard.SURE) {
            if (!knowsTheWay) return StepOutcome.NeedsMind(step, "surprise", "The screen is not what the plan expected")
            record("surprise", "Unexpected screen, but the step's control is clear: going on")
        }
        if ((r.fitsPlan ?: 1.0) < 1 - FusedBoard.SURE && !knowsTheWay) return StepOutcome.NeedsMind(step, "drift", "The screen doesn't fit the step")
        if ((r.divergence ?: 0) >= 2 && !knowsTheWay) return StepOutcome.NeedsMind(step, "divergence", "The run looks ${FusedBoard.DIVERGENCE[r.divergence!!].replace('_', ' ')}")

        return when (val next = r.next) {
            null, FusedBoard.NEEDS_MIND -> StepOutcome.NeedsMind(step, "unsure", "The decision models weren't sure which control carries out the step" +
                (r.doubt?.let { ": $it" }.orEmpty()))
            FusedBoard.STEP_DONE -> {
                val verdict = step.expect?.let { ExpectCheck.check(it, screen, null, score.facts, settings) } ?: Verdict.UNKNOWN
                if (verdict == Verdict.MISSED) StepOutcome.NeedsMind(step, "unsure", "Said done, but the step's check doesn't hold")
                else StepOutcome.Done(step, verdict, rung, r.divergence ?: 0)
            }
            FusedBoard.SCROLL_DOWN, FusedBoard.SCROLL_UP ->
                act(step, "scroll", JSONObject().put("direction", if (next == FusedBoard.SCROLL_DOWN) "down" else "up"), screen, score, rung, null, retryStep = true)
            FusedBoard.BACK -> if (sinceOpened == 0) StepOutcome.NeedsMind(step, "drift", "This screen was just opened for the task and " +
                    "Back would close it. The step's control isn't here: choose another way on")
                else act(step, "back", JSONObject(), screen, score, rung, null, retryStep = true)
            FusedBoard.WAIT -> act(step, "wait", JSONObject().put("seconds", 2), screen, score, rung, null, retryStep = true)
            else -> {
                val control = screen.controls.firstOrNull { it.ref == next }
                    ?: return StepOutcome.NeedsMind(step, "unsure", "The pick isn't on the screen any more")
                if (r.nextSure < FusedBoard.ACT_SURE) return StepOutcome.NeedsMind(step, "unsure", "Not sure enough which control to use")
                val unplanned = r.risks.filterValues { it >= FusedBoard.RISK_BAR }.keys
                val risk = riskOf(step, control.label)
                when {
                    risk == Risk.UNDOABLE && unplanned.isNotEmpty() ->
                        StepOutcome.NeedsMind(step, "tripwire", "This move may ${unplanned.joinToString(", ") { it.replace('_', ' ') }}, which the plan didn't expect")
                    risk != Risk.UNDOABLE && tripwire && (r.matchesRequest ?: 0.0) < FusedBoard.YES ->
                        StepOutcome.NeedsMind(step, "tripwire", "This move may not be what the goal asked for")
                    risk != Risk.UNDOABLE -> StepOutcome.AtBarrier(step, control.ref, control.label)
                    else -> actOnRef(step, control, screen, score, rung)
                }
            }
        }
    }

    /** What was already put to the mind, so the same interruption on the same screen isn't raised at every try. */
    private val raised = HashSet<String>()
    private fun raisedKey(step: Step, screen: StepScreen, kind: String) = "${step.id}|${screen.pageKey}|$kind"

    /**
     * Whether the step can go on beside an interruption: the models are sure which control carries it out, and either sure
     * that nothing covers it, or the mind has already seen this interruption and said to go on. The usual checks on the
     * control itself (risk, barrier, approval) all still follow.
     */
    private fun goesOnBeside(step: Step, r: FusedBoard.Reading, screen: StepScreen, kind: String): Boolean {
        val sure = r.next != null && r.doubt == null && r.nextSure >= FusedBoard.ACT_SURE && screen.controls.any { it.ref == r.next }
        if (!sure) return false
        // For a press that can be taken back "probably not covered" will do: the press itself is refused on a covered control.
        val clear = r.inTheWay?.let { it <= if (step.risk == Risk.UNDOABLE) 1 - FusedBoard.CONFIRM else 1 - FusedBoard.SURE } == true
        if (!clear && raisedKey(step, screen, kind) !in raised) return false
        record("popup", "Went on beside a ${kind.replace('_', ' ')}")
        return true
    }

    /** Moves made since the plan opened this app, page or link; null when the plan opened nothing. */
    private var sinceOpened: Int? = null
    /** Back from a page the task just opened closes the page itself, and with it everything reached so far. */
    fun backWouldClose(): Boolean = sinceOpened == 0
    private fun countMove(name: String, moved: Boolean) {
        when {
            name in OPENERS -> sinceOpened = 0
            name == "back" -> sinceOpened = sinceOpened?.let { (it - 1).coerceAtLeast(0) }
            name == "home" -> sinceOpened = null
            moved && name in LEARNED_ACTIONS -> sinceOpened = sinceOpened?.plus(1)
        }
    }

    // ---- acting -----------------------------------------------------------------------------------------------------

    private fun actOnRef(step: Step, control: StepControl, screen: StepScreen, score: Score, rung: Int, gated: Boolean = false): StepOutcome {
        val args = JSONObject().put("ref", control.ref)
        val name = when (step.action) {
            "type_text" -> {
                val text = ToolSteps.text(step, score) ?: return StepOutcome.NeedsMind(step, "missing_fact", "The step needs a value that hasn't been found")
                args.put("text", text)
                if (step.args["press_enter"] == "true") args.put("press_enter", true)
                "type_text"
            }
            "long_press", "double_tap", "press_enter" -> step.action
            "scroll" -> { args.put("direction", step.args["direction"] ?: "down"); "scroll" }
            else -> "tap"
        }
        if (!gated && riskOf(step, control.label) != Risk.UNDOABLE) return StepOutcome.AtBarrier(step, control.ref, control.label)
        if (driver.wouldRepeat(name, control, screen)) return StepOutcome.UnconfirmedReveal(step, false)
        val target = if (!gated && riskOf(step, control.label) == Risk.UNDOABLE) Driver84.target(step, name, control) else null
        var live = screen
        var same = control
        if (target != null && driver.shouldRefresh(live)) {
            val current = read { eyes.look(false) }
            val rebound = current?.let { driver.rebind(screen, it, control) }
                ?: return StepOutcome.NeedsMind(step, "reveal_needs_view", "The menu opener changed while deciding. Inspect the current screen before acting.")
            live = current
            same = rebound
            args.put("ref", same.ref)
        }
        val ticket = target?.let { driver.prepare(step, score.goal.version, name, same, live) }
        if (target != null && ticket == null) return StepOutcome.NeedsMind(step, "reveal_needs_view",
            "The expected control cannot be established from this view. Inspect the current screen before acting.")
        return act(step, name, args, live, score, rung, same.label, reveal = ticket)
    }

    private fun verifyAlternate(step: Step, score: Score, before: StepScreen): StepOutcome {
        val from = driver.reserveBack(step, score.goal.version, before) ?: return StepOutcome.UnconfirmedReveal(step, false)
        val at = now()
        val r = runCatching { hands.execute(MindToolCall(id(), "back", "{}"), JSONObject()) }.getOrNull()
        stats = stats.copy(actMs = stats.actMs + (now() - at), byCode = stats.byCode + 1)
        val after = if (r?.ok == true && r.ownerWaitMs == 0L) {
            try {
                read { eyes.look(false) }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            } catch (_: Exception) { null }
        } else null
        val expected = step.expect?.let { after != null && ExpectCheck.check(it, after, before, score.facts, settings) == Verdict.HELD } ?: true
        val proved = driver.finishBack(from, after, at, r?.ok == true && expected)
        record("driver", if (proved) "Read-only alternate verified" else "Read-only alternate unconfirmed")
        return if (proved) {
            observed = after?.let { it to now() }
            StepOutcome.Done(step, Verdict.HELD, 0)
        } else StepOutcome.UnconfirmedReveal(step, false)
    }

    private fun act(step: Step, name: String, args: JSONObject, before: StepScreen, score: Score, rung: Int, label: String?,
                    retryStep: Boolean = false, reveal: Driver84.Ticket? = null): StepOutcome {
        val acting = now()
        val result: MindToolResult = runCatching { hands.execute(MindToolCall(id(), name, args.toString()), args) }
            .getOrElse { MindToolResult.error(it.message ?: "the action failed") }
        stats = stats.copy(actMs = stats.actMs + (now() - acting), byCode = stats.byCode + if (rung == 0) 1 else 0)
        record("act", "${describe(name, label, args)} (rung $rung)" + if (result.ok) "" else " — failed: ${result.brief}")
        // Preserve the original tool/gates. A denied or interrupted reveal is never converted into success by a readback.
        var after = if (reveal == null) read { eyes.look(false) } else null
        if (reveal != null) {
            val (proof, final) = if (result.ok && result.ownerWaitMs == 0L) {
                try {
                    driver.confirm(reveal, { read { eyes.look(false) } }) {
                        ExpectCheck.check(step.expect!!, it, before, score.facts, settings) == Verdict.HELD
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    Driver84.Proof.UNVERIFIED to null
                } catch (_: Exception) {
                    Driver84.Proof.UNVERIFIED to null
                }
            } else Driver84.Proof.UNVERIFIED to null
            if (proof != Driver84.Proof.CONFIRMED) {
                observed = null
                val replan = driver.failed(reveal, proof)
                record("driver", if (replan) "Reveal had no effect; a different read-only route is needed" else "Reveal unconfirmed")
                return when (val call = breaker.action("$name:reveal", before.pageKey, progressed = false)) {
                    is Breaker.Call.Stop, is Breaker.Call.CheckIn -> StepOutcome.UnconfirmedReveal(step, false)
                    else -> StepOutcome.UnconfirmedReveal(step, replan)
                }
            }
            record("driver", "Reveal independently confirmed")
            after = final
        }
        // Alpha 143: a step the plan gave no check still has to show it happened: an opened app is the one in front, a
        // tap changed the screen. "The tool said ok" is not proof.
        val expect = step.expect ?: implied(name, args)
        if (result.ok && reveal == null && !retryStep && expect != null && !(expect == Expect.Changed && result.screenProof != null))
            after = awaitLate(name, step.expect == null, expect, before, after, score)
        if (result.ok) countMove(name, moved = after != null && after.fingerprint != before.fingerprint)
        // A controlled transition does not publish a fact before observation supports it.
        if (result.ok) step.args["as"]?.takeIf { FACT_NAME.matches(it) }?.let { record("fact:$it", result.text.take(Score.MAX_FACT)) }
        observed = after?.let { it to now() }
        val key = "$name:${label ?: args.optString("app", args.optString("url", ""))}"
        if (!result.ok) {
            return when (val call = breaker.action(key, before.pageKey, progressed = false)) {
                is Breaker.Call.Stop, is Breaker.Call.CheckIn -> StepOutcome.Halt(step, call)
                else -> StepOutcome.Missed(step, result.brief)
            }
        }
        if (retryStep) {
            // A scroll, Back or wait is a move towards the step, not the step: decide again on the new screen.
            return when (val call = breaker.action(key, before.pageKey, progressed = after?.fingerprint != before.fingerprint)) {
                is Breaker.Call.Stop, is Breaker.Call.CheckIn -> StepOutcome.Halt(step, call)
                Breaker.Call.Climb -> StepOutcome.NeedsMind(step, "stuck", "Moving around didn't reach the step's control")
                else -> run(step, score)
            }
        }
        val verdict = when {
            after == null -> Verdict.UNKNOWN
            // Alpha 144: "a tap is the kind of tool that changes screens" is not proof; what the phone showed is.
            expect == Expect.Changed && step.expect == null && result.screenProof != null -> Verdict.HELD
            expect != null -> judge(name, step.expect == null, expect, after, before, score.facts)
            result.changedScreen -> Verdict.HELD
            else -> Verdict.UNKNOWN
        }
        when (val call = breaker.action(key, before.pageKey, progressed = verdict == Verdict.HELD || (expect == null && result.changedScreen))) {
            is Breaker.Call.Stop, is Breaker.Call.CheckIn -> return StepOutcome.Halt(step, call)
            else -> Unit
        }
        remember(describe(name, label, args), verdict, after)
        // Plan 72: a proven tap teaches this app's memory; a tap that missed counts against what memory said.
        if (label != null && name in LEARNED_ACTIONS && after != null) runCatching {
            when (verdict) {
                Verdict.HELD -> memory?.proven(before, label, after)
                Verdict.MISSED -> memory?.failed(before, label)
                Verdict.UNKNOWN -> Unit
            }
        }
        return when (verdict) {
            Verdict.MISSED -> StepOutcome.Missed(step, "Expected ${ExpectCheck.describe(expect!!)}, and it isn't so")
            Verdict.UNKNOWN -> { pendingVerify = expect?.let { step to it }; breaker.stepDone(); StepOutcome.Done(step, verdict, rung) }
            Verdict.HELD -> { breaker.stepDone(); StepOutcome.Done(step, verdict, rung) }
        }
    }

    /**
     * The phone stops waiting at the first thing that changes after a move: a pressed button, a spinner, an empty page.
     * What the step expects often comes a moment later. Before a step is called missed (which wakes the mind on a
     * half-loaded page and counts against the tap in the app's memory), look again until it is there, the screen has come
     * to rest without it, or [LATE_MS] is over. This only reads: nothing is pressed again and no model is asked.
     */
    private fun awaitLate(name: String, implied: Boolean, expect: Expect, before: StepScreen, first: StepScreen?, score: Score): StepScreen? {
        fun late(s: StepScreen?) = s == null || (!s.sensitive && judge(name, implied, expect, s, before, score.facts) == Verdict.MISSED)
        if (!late(first) || !onScreen(expect, score.facts)) return first
        val from = now()
        var latest = first
        var restSince = from
        repeat(LATE_LOOKS) { i ->
            val rest = if (latest != null && latest!!.fingerprint == before.fingerprint) UNMOVED_MS else REST_MS
            val resting = latest != null && !latest!!.weak && name !in OPENERS && now() - restSince >= rest
            if (!driverActive() || resting || now() - from >= LATE_MS) return latest
            val seen = try {
                repeat(minOf(i + 1, 3)) { settlePause() }
                if (!driverActive()) return latest
                read { eyes.look(false) }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return latest
            } catch (_: Exception) { null } ?: return@repeat
            if (seen.fingerprint != latest?.fingerprint) restSince = now()
            latest = seen
            if (!late(seen)) {
                if (!seen.sensitive) record("late", "${ExpectCheck.describe(expect)}: there after ${now() - from} ms more")
                return seen
            }
        }
        return latest
    }

    /**
     * Driver 9.3: a swipe stays on its own screen: the next photo, a moved board, the next card. When nobody wrote what it
     * should bring and other words appeared, that is not a miss, and not proof either (an advert moves by itself): it stays
     * open and the next question to the reader settles it. A page on which no word moved is a miss as before.
     */
    private fun judge(name: String, implied: Boolean, expect: Expect, now: StepScreen, before: StepScreen, facts: List<Fact>): Verdict {
        val verdict = ExpectCheck.check(expect, now, before, facts, settings)
        return if (verdict == Verdict.MISSED && implied && name == "swipe" && expect == Expect.Changed &&
            now.allText().toSet() != before.allText().toSet()) Verdict.UNKNOWN else verdict
    }

    /** Whether looking again can settle [e]: a fact that was never found doesn't appear by waiting. */
    private fun onScreen(e: Expect, facts: List<Fact>): Boolean = when (e) {
        is Expect.HasFact -> facts.any { it.name == e.name }
        is Expect.All -> e.parts.all { onScreen(it, facts) }
        else -> true
    }

    /**
     * Plan 75 alpha 146: the screen read right after the last move is the screen the next move starts from, so it is used
     * once instead of being read again (a read is a few hundred ms). Only while it is fresh: a move waits at most
     * [OBSERVED_MAX_AGE_MS] for the decision, and anything older is read again.
     */
    private var observed: Pair<StepScreen, Long>? = null

    private fun takeObserved(): StepScreen? {
        val (screen, at) = observed ?: return null
        observed = null
        if (now() - at > OBSERVED_MAX_AGE_MS) return null
        stats = stats.copy(reused = stats.reused + 1)
        return screen
    }

    /**
     * Plan 75 alpha 146 (R1.5): the models split on an easy-to-undo move. One short follow-up asks only the disputed
     * controls, with the same screenshot, and its pick is used only when it is clean and sure. The other answers of the
     * first call (orders, plan fit, risks) are kept; only the pick changes. Anything else is no settle: the mind decides.
     */
    private fun settle(combined: FusedBoard.Reading, ask: FusedBoard.Ask, readings: List<FusedBoard.Reading>): FusedBoard.Reading? {
        val picks = readings.mapNotNull { it.next }.filter { !FusedBoard.isVerb(it) && it != FusedBoard.NEEDS_MIND }.distinct()
        val disputed = ask.screen.controls.filter { it.ref in picks }
        if (picks.size < 2 || disputed.size < 2) return null
        val narrow = ask.copy(candidates = disputed)
        stats = stats.copy(settles = stats.settles + 1)
        val follow = FusedBoard.combine(runCatching { board.ask(FusedBoard.request(narrow), narrow) }.getOrDefault(emptyList()), undoable = true)
            ?: return null
        val pick = follow.next ?: return null
        if (FusedBoard.isVerb(pick) || pick == FusedBoard.NEEDS_MIND) return null
        if (follow.nextSure < SETTLE_SURE || follow.doubt != null || disputed.none { it.ref == pick }) return null
        stats = stats.copy(settled = stats.settled + 1)
        return combined.copy(next = pick, nextSure = follow.nextSure, doubt = null)
    }

    private fun ask(step: Step, screen: StepScreen, score: Score, tripwire: Boolean, image: Boolean): FusedBoard.Reading? {
        val milestone = score.plan?.milestones?.firstOrNull { m -> m.steps.any { it.id == step.id } }?.title.orEmpty()
        val known = runCatching { memory?.known(screen) }.getOrNull().orEmpty()
        val ask = FusedBoard.Ask(score.goal.text, milestone, step, screen, FusedBoard.shortlist(screen, step), pendingVerify?.second,
            score.orders, tripwire, image, history = moves.toList(), known = known)
        asks++
        val deciding = now()
        val readings = com.cyclone.mobile.record.StepClock.time("decide") { runCatching { board.ask(FusedBoard.request(ask), ask) }.getOrDefault(emptyList()) }
        val pickRisk = readings.firstNotNullOfOrNull { r -> screen.controls.firstOrNull { it.ref == r.next } }?.let { riskOf(step, it.label) } ?: step.risk
        val undoable = pickRisk == Risk.UNDOABLE
        val combined = FusedBoard.combine(readings, undoable = undoable)
        val split = readings.size > 1 && readings.map { it.next }.distinct().size > 1
        stats = stats.copy(asked = stats.asked + 1, decideMs = stats.decideMs + (now() - deciding),
            noAnswer = stats.noAnswer + if (readings.isEmpty()) 1 else 0,
            splits = stats.splits + if (split) 1 else 0,
            doubts = stats.doubts + if (readings.any { it.doubt != null }) 1 else 0)
        // Only an easy-to-undo move without a tripwire may be settled by a follow-up; the strict rule stays for the rest.
        com.cyclone.mobile.record.StepClock.event("decide") { decided(step, screen, ask, readings, combined, now() - deciding) }
        val reading = combined ?: return null
        if (split && reading.next == FusedBoard.NEEDS_MIND && undoable && !tripwire) settle(reading, ask, readings)?.let { return it }
        return reading
    }

    /** What each decision model said about this step, for the run record. */
    private fun decided(step: Step, screen: StepScreen, ask: FusedBoard.Ask, readings: List<FusedBoard.Reading>, combined: FusedBoard.Reading?, ms: Long): JSONObject {
        fun name(ref: String?) = ref?.let { r -> screen.controls.firstOrNull { it.ref == r }?.let { "$r \"${it.label.take(60)}\"" } ?: r } ?: "no answer"
        fun two(value: Double?): Any = value?.let { Math.round(it * 100) / 100.0 } ?: JSONObject.NULL
        fun line(r: FusedBoard.Reading) = JSONObject().put("pick", name(r.next)).put("sure", two(r.nextSure)).put("doubt", r.doubt ?: JSONObject.NULL)
            .put("fits", two(r.fitsPlan)).put("surprise", two(r.surprise)).put("before", two(r.verified)).put("blocked", r.blockedBy ?: JSONObject.NULL)
            .put("popup", r.popup ?: JSONObject.NULL).put("inTheWay", two(r.inTheWay)).put("orders", org.json.JSONArray(r.ordersFired))
        return JSONObject().put("name", step.action).put("target", step.target?.take(160) ?: JSONObject.NULL).put("ms", ms)
            .put("controls", ask.candidates.size).put("picture", ask.withImage).put("weak", screen.weak)
            .put("said", org.json.JSONArray(readings.map(::line))).put("together", combined?.let(::line) ?: JSONObject.NULL)
    }

    // ---- code decisions ---------------------------------------------------------------------------------------------

    /** One line per move for the next calls: what was done and whether the phone proved it. */
    private fun remember(what: String, verdict: Verdict, after: StepScreen?) {
        val proof = when (verdict) {
            Verdict.HELD -> "proven"
            Verdict.MISSED -> "didn't happen"
            Verdict.UNKNOWN -> "not proven yet"
        }
        moves.addLast("$what → $proof" + (after?.let { " (now: ${it.appLabel}${it.pageKey.takeIf(String::isNotBlank)?.let { k -> ", page $k" }.orEmpty()})" }.orEmpty()))
        while (moves.size > FusedBoard.MAX_HISTORY) moves.removeFirst()
    }

    /** Alpha 143: the check a step implies when the plan wrote none. Null when the tool's own result is the proof. */
    private fun implied(name: String, args: JSONObject): Expect? = when (name) {
        "open_app" -> args.optString("app").trim().takeIf { it.isNotBlank() && it != "null" }?.let { Expect.AppIs(it) }
        "tap", "long_press", "double_tap", "swipe" -> Expect.Changed
        else -> null
    }

    /** The control the mind named by its ref, while it is still the one the mind saw: the same ref with the same words. */
    private fun named(step: Step, screen: StepScreen): StepControl? {
        val ref = step.args[REF] ?: return null
        val words = step.args[REF_WORDS] ?: return null
        return screen.controls.firstOrNull { it.ref == ref && it.label == words }
    }

    /** The one control whose label is the step's target, or contains it when no other control does. */
    private fun codeTarget(step: Step, screen: StepScreen): StepControl? {
        val target = step.target?.let(InstantGrammar::normalize)?.takeIf { it.isNotBlank() } ?: return null
        val exact = screen.controls.filter { InstantGrammar.normalize(it.label) == target }
        if (exact.size == 1) return exact.single()
        if (exact.size > 1) return null
        return screen.controls.filter { InstantGrammar.normalize(it.label).contains(target) }.singleOrNull()
    }

    /** The plan's risk, raised by code when the control's own words are irreversible. Never lowered. */
    private fun riskOf(step: Step, label: String): Risk =
        if (com.cyclone.mobile.mind.pilot.Pilot.irreversible(label)) step.risk.atLeast(Risk.GATED) else step.risk

    private fun describe(name: String, label: String?, args: JSONObject): String = when (name) {
        "tap" -> "Tapped \"${label.orEmpty()}\""
        "type_text" -> "Typed into \"${label.orEmpty()}\""
        "scroll" -> "Scrolled ${args.optString("direction", "down")}"
        "back" -> "Pressed Back"
        "home" -> "Went Home"
        "wait" -> "Waited"
        "open_app" -> "Opened ${args.optString("app")}"
        "open_link" -> "Opened a link"
        "swipe" -> "Swiped ${args.optString("direction")}"
        "open_settings" -> "Opened Settings ${args.optString("page")}"
        else -> name.replace('_', ' ').replaceFirstChar { it.uppercase() } + (label?.let { " \"$it\"" } ?: "")
    }

    private fun id() = "one-${++calls}"

    companion object {
        /** Reads of one screen before it counts as unreadable (the first read and two retries). */
        const val SCREEN_READS = 3
        /** Interruptions the crew may close by itself; anything else asks the mind. */
        val AUTO_DISMISS = setOf("cookie_banner", "rating_prompt", "update_prompt", "ad")
        /** What a step may go on beside when it doesn't cover the step's control. A permission prompt is never one of them. */
        val BESIDE = setOf("cookie_banner", "rating_prompt", "update_prompt", "ad", "other")
        /** How long, and how often at most, a step looks for something that comes late. */
        const val LATE_MS = 2_500L
        const val LATE_LOOKS = 10
        /** A page that has changed and then stood still this long has finished loading. */
        const val REST_MS = 1_200L
        /** Nothing moved at all: the phone already waited for a first change before this. */
        const val UNMOVED_MS = 600L
        val OPENERS = setOf("open_app", "open_link", "open_settings")
        /** In a step's args: the control a mind named while looking at this very screen, and the words it carried. */
        const val REF = "ref"
        const val REF_WORDS = "ref_words"
        /** Actions that always carry the risk questions, whatever the plan says. */
        val TRIPWIRE_ACTIONS = setOf("type_text", "press_enter")
        /** Moves the app memory learns from: taps on a control, never typing. */
        val LEARNED_ACTIONS = setOf("tap", "long_press", "double_tap")
        const val MAX_POPUPS_PER_STEP = 2
        /** Plan 75 alpha 146: how sure the follow-up must be to settle a split on an easy-to-undo move. */
        const val SETTLE_SURE = 0.8
        /** Plan 75 alpha 146: how old a read after a move may be and still start the next move. */
        const val OBSERVED_MAX_AGE_MS = 2_000L
        private val FACT_NAME = Regex("^[a-z][a-z0-9_]{0,40}$")
    }
}
