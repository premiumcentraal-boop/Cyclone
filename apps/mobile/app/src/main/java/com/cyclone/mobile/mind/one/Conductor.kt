package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.MindConversation
import com.cyclone.mobile.mind.MindMessage
import com.cyclone.mobile.mind.MindModel
import com.cyclone.mobile.mind.MindModelError
import com.cyclone.mobile.mind.mission.RunWorkFence
import com.cyclone.mobile.mind.MindModelReply
import com.cyclone.mobile.mind.MindModelRequest
import com.cyclone.mobile.mind.MindToolSpec
import com.cyclone.mobile.mind.StreamingMindModel
import com.cyclone.mobile.mind.modes.InstantGrammar

/** Plan 69 §5.5: the wheel is today's Mind loop, driving turn by turn inside the same conversation. */
interface Wheel {
    /** The tools the wheel offers; wake requests carry them once the wheel has been used, so the history stays valid. */
    fun specs(): List<MindToolSpec>
    fun drive(conversation: MindConversation, why: String): WheelEnd
    /** Driver 9.3: the same drive, in touch with the run around it. A wheel that needs none of that ignores [run]. */
    fun drive(conversation: MindConversation, why: String, run: WheelRun): WheelEnd = drive(conversation, why)
}

/**
 * Driver 9.3: what the run gives the wheel and hears back. Whoever drives, the owner's words, the time limit, the cost and
 * the journal are the same.
 */
interface WheelRun {
    /** What the owner said since the last turn. */
    fun messages(): List<String> = emptyList()
    /** Changes of the task since the last turn; each is a new goal version, already kept in the run. */
    fun steers(): List<String> = emptyList()
    /** Working time left; null when the owner set no limit. */
    fun leftMs(): Long? = null
    /** Driver 9.5: time since the task began, waiting included; null when nobody keeps it. */
    fun sinceStartMs(): Long? = null
    /** Time that went to waiting for the owner. */
    fun waited(ms: Long) {}
    /** One model call of the wheel, for the cost and the run record. */
    fun spent(model: MindModel, reply: MindModelReply?, ms: Long) {}
    /** The owner had a part in the tool that is reported next: a yes, an answer, a hand on the phone. */
    fun asked() {}
    /** One tool the wheel used, in a line. */
    fun moved(line: String, ok: Boolean) {}
    /** A turn ended: the run is kept, so it can go on after an interruption. */
    fun turnEnded() {}
}

sealed interface WheelEnd {
    /** The mind wrote the plan for the rest (plan_write): the crew takes over again. */
    data class HandedBack(val lines: String) : WheelEnd
    data class Finished(val summary: String, val evidence: String? = null) : WheelEnd
    data class GaveUp(val summary: String) : WheelEnd
    data class Paused(val summary: String) : WheelEnd
    data class Failed(val summary: String) : WheelEnd
    data object Cancelled : WheelEnd
}

/** The owner as the conductor reaches them: stops, steers, questions and the check-in card. */
interface OwnerLine {
    fun cancelled(): Boolean = false
    /** Steers sent since the last call (each is a new goal version). */
    fun steers(): List<String> = emptyList()
    /** Messages the owner sent while the run works (not a steer): the mind reads them at its next wake. */
    fun messages(): List<String> = emptyList()
    /** Plan 38: the owner paused the run; it holds before its next step. */
    fun paused(): Boolean = false
    /** A question that only the owner can answer. Null: no answer (stopped, or the owner went away). */
    fun ask(question: String, choices: List<String>): String?
    /** Plan 69 §7: "This seems stuck on ⟨reason⟩. Keep going, change course, or stop?" */
    fun checkIn(reason: String): CheckIn
}

sealed interface CheckIn {
    data object KeepGoing : CheckIn
    data object Stop : CheckIn
    data class Steer(val text: String) : CheckIn
}

interface ConductorListener {
    fun onScore(score: Score) {}
    fun onWake(kind: WakeKind, trigger: String, reason: String) {}
    fun onNotice(text: String) {}
    /** After every step and wake: the run's state, for the journal (a resume after process death reloads it). */
    fun onCheckpoint(score: Score, conversation: MindConversation) {}
}

enum class RunEnd { DONE, UNCONFIRMED, GAVE_UP, FAILED, STOPPED, CANCELLED, PAUSED }

data class ConductorOutcome(
    val end: RunEnd,
    val summary: String,
    val score: Score,
    val wakes: Int,
    val handedOver: Boolean,
    val evidence: String? = null,
)

/** The two profiles of the one conductor (plan 69 §2, §6). */
data class Profile(
    val difficulty: Difficulty,
    /** Flash: replans before it hands over. Null: free. */
    val maxReplans: Int?,
    /** Flash: plan steps before it hands over. */
    val maxSteps: Int?,
    /** Flash: surprises in one milestone before it hands over. */
    val maxSurprises: Int?,
    /** Mind: glances on chosen milestones and forced reviews before consequential ones; barriers wait for them. */
    val reviews: Boolean,
    /** Mind: the conversation is compacted past the owner's limit. */
    val compacts: Boolean,
    /** Flash: the plan streams into action. */
    val streams: Boolean,
    /** Plan 75 alpha 147: a barrier waits for the first officer's check; a doubt goes to the captain (Flash). */
    val barrierReview: Boolean = false,
    /** Existing consequential milestone precheck for Flash. This flag does not enable optional completed-milestone reviews. */
    val glances: Boolean = false,
) {
    companion object {
        val MIND = Profile(Difficulty.MIND, null, null, null, reviews = true, compacts = true, streams = false)
        val FLASH = Profile(Difficulty.FLASH, maxReplans = 3, maxSteps = 12, maxSurprises = 2, reviews = false, compacts = false, streams = true,
            barrierReview = true, glances = true)

        /**
         * 5.4: a light request drives itself from the first turn too, with the model the owner chose. It used to be planned by
         * another model and carried out by the small ones: a look-up lost 25 of its 63 seconds to steps they doubted, while the
         * same kind of question at the wheel lost none. Only a Lab arm that measures that way still runs it.
         */
        fun of(light: Boolean, lab: Boolean): Profile = if (light && lab) FLASH else MIND

        /** A light run starts folded. It opens its card when it was handed over, or turns out not to be that light. */
        fun opensCard(profile: Profile, now: Difficulty, workedMs: Long): Boolean =
            if (profile.difficulty == Difficulty.FLASH) now == Difficulty.MIND else workedMs >= LIGHT_MS

        private const val LIGHT_MS = 8_000L
    }
}

/**
 * Plan 69 §5–§8: the one conductor, with a Mind profile (OneMind) and a Flash profile (the Flash mind).
 *
 * One append-only conversation per run: each wake appends a code-built briefing and the mind's typed reply, so the
 * provider's prompt cache keeps hitting. Between wakes the crew runs the plan. The conductor:
 *
 * - wakes the mind with the four kinds (Glance, Consult, Replan, the wheel), each at its effort;
 * - holds work at barriers while a review is open, lets the crew go on with easy-to-undo moves during a glance, and
 *   takes them back when the glance disagrees;
 * - applies local replans and detours (a stack, at most 3 deep);
 * - treats a doubted finish as not done (at most 2 re-checks, then "Couldn't confirm: please check");
 * - asks the owner a quick check-in when the run spirals;
 * - hands a Flash run over to OneMind automatically, once;
 * - compacts a Mind conversation only past the owner's limit.
 *
 * Code still owns safety: every action goes through the crew's hands, whose gates and approvals are unchanged. Pure
 * apart from what the crew, the models, the wheel and the owner do.
 */
class Conductor(
    private val runId: String,
    private val goalText: String,
    profile: Profile,
    private val crew: Crew,
    /** The owner's selected model, at low effort or at the owner's effort. */
    private val brain: (Effort) -> MindModel,
    private val owner: OwnerLine,
    private val wheel: Wheel? = null,
    private val compactor: Compactor = Compactor(),
    private val breaker: Breaker = Breaker(),
    val ledger: Ledger = Ledger(),
    private val listener: ConductorListener = object : ConductorListener {},
    /** The phone's state for the system prompt; never secrets. */
    private val situation: () -> String = { "" },
    /** Where a glance runs; the crew keeps going meanwhile. A direct call runs it before the next step. */
    private val glanceRunner: (() -> Unit) -> Unit = { task -> Thread(task, "onemind-glance").apply { isDaemon = true }.start() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val callMs: Long = 120_000L,
    /** A run that already has a Score: an Instant run handed up (the baton), or a run resumed from its journal. */
    start: Score? = null,
    /** A resumed run's conversation; with it the run continues instead of planning again. */
    resumed: MindConversation? = null,
    /** A verified run's plan for the same request (plan 69 §10): the crew starts on it with no planning call. */
    private val recipe: Plan? = null,
    /** What the first briefing also carries: memory, recent missions, an attachment, the Instant baton. */
    opening: List<String> = emptyList(),
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    /**
     * Plan 75 (alpha 145): the owner's backup model, used from the first call the selected model can't answer until the
     * run ends. Null: the selected model only, as before.
     */
    private val backup: ((Effort) -> MindModel)? = null,
    /** Plan 75: the owner's working time for this run (time waiting on the owner and paused doesn't count). Null: none. */
    private val workingMs: Long? = null,
    /** Working time a resumed run already spent. */
    private val spentMs: Long = 0L,
    /** Plan 75 alpha 147: the first officer's model for a Flash run (null: the captain answers everything, as before). */
    private val firstOfficer: ((Effort) -> MindModel)? = null,
    private val runFence: RunWorkFence? = null,
    private val afterResume: () -> Unit = {},
    /**
     * Driver 9.3: a Mind run starts at the wheel. The first turn is already a move, instead of a plan for a screen nobody has
     * seen yet; long routine work still goes to the crew, and a crew that is stuck gives the wheel back.
     */
    private val wheelFirst: Boolean = false,
    /** Writes down the way through the apps while OneMind steers itself, as advice for the same request later. */
    private val recorder: RouteRecorder? = null,
    private val route: Route? = null,
    /** Known ways: writes down the steps a later run can repeat without the AI. It only listens. */
    private val ways: WayRecorder? = null,
) {
    private var profile = profile
    var score: Score = (start ?: Score.start(runId, profile.difficulty, goalText, clock())).copy(difficulty = profile.difficulty)
        private set
    var conversation = resumed ?: MindConversation(listOf(MindMessage.System(systemPrompt())))
        private set
    private val resuming = resumed != null
    private var pendingNotes = opening.filter { it.isNotBlank() }
    var wakes = 0
        private set
    private var seenSeq = 0L
    private var handedOver = false
    private var usedWheel = false
    /** How often a stuck crew gave the wheel back; past [MAX_RESCUES] the run stops and says so. */
    private var rescues = 0
    /** Finishes that were doubted; the next one follows a fresh look at what was missing. */
    private var doubtedFinishes = 0
    /** The moves made when a finish was last doubted. */
    private var movesAtDoubt = 0
    private var doubtedAnswer: String? = null
    /** The controls the mind was shown last, so a ref it answers with is tied to the words it saw there. */
    private var shown: Map<String, String> = emptyMap()
    private var replans = 0
    private val stepsRun = HashSet<String>()
    private var surprises = 0
    private var minorDoubts = 0
    private var currentMilestone: String? = null
    private var milestoneStartIndex = 1
    private val reviewed = HashSet<String>()
    /** A resumed run conservatively takes no fresh optional review rather than resetting its budget. */
    private var optionalMilestoneReviewAvailable = !resuming
    /** Alpha 144: milestones whose recovery ladder already ran (once each). */
    private val recovered = HashSet<String>()
    private val askedOnce = HashSet<String>()
    private val detours = ArrayDeque<Plan>()
    private var glance: PendingGlance? = null
    private val movesSinceGlance = mutableListOf<String>()
    private var feed: Feed? = null
    private var depth = 0
    /** Plan 75: true once the run moved to the backup model; it stays there. */
    private var switched = false
    private val startedAt = clock() - spentMs
    /** Time spent waiting for the owner (a check-in, a question) or paused: not working time. */
    private var waitedMs = 0L
    private var observedGeneration = runFence?.generation() ?: 0L

    private fun generation() = runFence?.snapshot()?.generation ?: 0L
    private fun current(generation: Long) = !owner.cancelled() && !owner.paused() && runFence?.permits(generation) != false
    private fun <T> scoped(generation: Long, work: () -> T): T =
        if (runFence == null) work() else runFence.withGeneration(generation, work)

    /** The model for [effort]: the selected one, or the backup once the run switched to it. */
    /** Plan 75 alpha 147: the officer's model once built; set aside when it failed (the captain answers from then on). */
    private var officerModel: MindModel? = null
    private var officerFailed = false
    /** Plan 75 alpha 147: the done check the run started with. A re-plan keeps it (the contract). */
    private var contractDone: Expect? = score.plan?.done
    /** Plan 75 alpha 147: the last answer read came from the officer, and for which wake. */
    private var lastAnswerFromOfficer = false
    private var lastAnswerKind: WakeKind? = null

    /** The model that answers a wake of [kind]: the officer for a Flash run's plan, consults and glances, else the captain. */
    /**
     * Driver 9.2: the first answer to a hitch is a quick one (low effort), the way a person tries the obvious thing first.
     * Only when that didn't get the run going again does the next hitch get the owner's full effort. The first plan, a
     * changed goal and the wheel always do.
     */
    private var hitches = 0
    private var quick = false
    private fun effortFor(kind: WakeKind, trigger: String): Effort {
        if (kind != WakeKind.REPLAN || trigger !in HITCHES) return kind.effort
        return if (hitches++ == 0) Effort.LOW else kind.effort
    }

    private fun modelFor(kind: WakeKind): MindModel {
        val officer = firstOfficer
        if (officer != null && profile.difficulty == Difficulty.FLASH && FirstOfficer.answers(kind) && !officerFailed) {
            return officerModel ?: officer(Effort.LOW).also { officerModel = it }
        }
        return captain(if (quick) Effort.LOW else kind.effort)
    }

    /** The captain: the owner's model at [effort], or the backup once the run switched to it. */
    private fun captain(effort: Effort): MindModel = (if (switched) backup else null)?.invoke(effort) ?: brain(effort)

    /** Working time so far: the run's time less what it spent waiting on the owner. */
    private fun sinceStart(): Long = (clock() - startedAt).coerceAtLeast(0L)
    fun workedMs(): Long = (clock() - startedAt - waitedMs).coerceAtLeast(0L)

    private inline fun <T> waiting(block: () -> T): T {
        val from = clock()
        try { return block() } finally { waitedMs += clock() - from }
    }

    private class End(val outcome: ConductorOutcome) : RuntimeException(null, null, false, false)

    fun run(): ConductorOutcome = try {
        publish()
        when {
            resuming && driving() && score.plan == null -> startAtWheel("resumed", "The run was interrupted and resumed: the phone may have changed since")
            resuming -> {
                currentStep()?.let(::retry)
                wake(WakeKind.REPLAN, "resumed", "The run was interrupted and resumed: the phone may have changed since", null, screen = true)
            }
            recipe != null -> {
                contractDone = recipe.done
                score = score.replan(recipe.copy(milestones = recipe.milestones.map { m ->
                    m.copy(state = MilestoneState.TODO, steps = m.steps.map { it.copy(state = StepState.TODO) })
                })).event("recipe", "Started from a recipe: this request ran this way before and was checked", clock())
            }
            driving() -> startAtWheel("start", "A new task")
            else -> plan(WakeKind.PLAN, "start", "A new task")
        }
        loop()
    } catch (end: End) {
        glance = null
        end.outcome
    }

    // ---- the run ----------------------------------------------------------------------------------------------------

    private fun loop(): Nothing {
        while (true) {
            if (owner.cancelled()) end(RunEnd.CANCELLED, "Stopped by the owner.")
            holdWhilePaused()
            outOfTime()
            steers()
            pollGlance()
            owner.messages().filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { said ->
                said.forEach { score = score.event("owner", "The owner says: ${it.take(200)}", clock()) }
                currentStep()?.let(::retry)
                wake(WakeKind.CONSULT, "owner_message", "The owner sent a message: ${said.joinToString(" / ").take(400)}", currentStep())
                continue
            }
            StandingOrders.firedByFacts(score).firstOrNull()?.let { o ->
                score = StandingOrders.spend(score, o.id)
                wake(WakeKind.CONSULT, "order", "Your order fired: ${o.text}", null)
                continue
            }
            val next = nextStep()
            if (next == null) { planEnded(); continue }
            val (milestone, step) = next
            val generation = generation()
            if (!current(generation)) continue
            enter(milestone)
            profile.maxSteps?.let { max -> if (stepsRun.add(step.id) && stepsRun.size > max) { handover("the Flash run passed $max steps"); continue } }
            score = score.mark(step.id, StepState.RUNNING)
            val outcome = scoped(generation) {
                runCatching { crew.run(step, score) }
                    .getOrElse { StepOutcome.NeedsMind(step, "crew_error", "The crew failed: ${it.message ?: it.javaClass.simpleName}") }
            }
            drainCrew()
            if (!current(generation) && outcome !is StepOutcome.Done) {
                // A stale decision was not permission to cross a barrier or try the same mutation blindly.
                if (owner.cancelled()) end(RunEnd.CANCELLED, "Stopped by the owner.")
                holdWhilePaused()
                retry(step)
                wake(WakeKind.REPLAN, "resumed", "The owner paused this step. Read the current screen before any action; do not repeat an effect that may already have happened", step, screen = true)
            } else handle(outcome)
            publish()
            checkpoint()
        }
    }

    private fun holdWhilePaused() {
        if (owner.cancelled()) end(RunEnd.CANCELLED, "Stopped by the owner.")
        val paused = owner.paused()
        if (paused) {
            score = score.event("pause", "Paused by the owner", clock())
            publish()
            waiting { while (owner.paused() && !owner.cancelled()) sleep(PAUSE_POLL_MS) }
        }
        if (owner.cancelled()) end(RunEnd.CANCELLED, "Stopped by the owner.")
        val latest = generation()
        if (paused || latest != observedGeneration) {
            observedGeneration = latest
            glance = null
            movesSinceGlance.clear()
            conversation.invalidateScreenImages()
            conversation.forgetReasoning()
            // Forget cached screen references; the next briefing or crew step must observe again.
            scoped(latest, afterResume)
            score = score.event("pause", "Resumed with fresh observations", clock())
        }
    }

    private fun checkpoint() = runCatching { listener.onCheckpoint(score, conversation) }

    private fun handle(o: StepOutcome) {
        when (o) {
            is StepOutcome.Done -> {
                score = score.mark(o.step.id, StepState.DONE).event("step", "✓ ${line(o.step)} (rung ${o.rung})", clock(), o.step.id)
                if (o.verdict == Verdict.HELD) hitches = 0 // proven progress: the next hitch is a new one
                if (glance != null) movesSinceGlance += o.step.id
                if (o.divergence == 1 && ++minorDoubts >= 2) {
                    minorDoubts = 0
                    wake(WakeKind.REPLAN, "divergence", "The run looked slightly off course twice in this milestone", o.step, screen = true)
                }
                milestoneEnd()
            }
            is StepOutcome.Branched -> {
                score = score.mark(o.step.id, StepState.SKIPPED).event("branch", "Skipped ${line(o.step)}: ${o.condition}", clock(), o.step.id)
                when (o.action) {
                    Branch.BranchAction.SKIP -> milestoneEnd()
                    Branch.BranchAction.NEXT_MILESTONE -> { skipRestOfMilestone(); milestoneEnd() }
                    Branch.BranchAction.DONE -> { skipRestOfMilestone(); planEnded() }
                }
            }
            is StepOutcome.UnconfirmedReveal -> replanReveal(o)
            is StepOutcome.Missed -> { retry(o.step); wake(WakeKind.REPLAN, "missed", o.reason, o.step, screen = true) }
            is StepOutcome.PreviousMissed -> {
                retry(o.step)
                currentStep()?.let { retry(it) }
                wake(WakeKind.REPLAN, "previous_missed", "The step before (${line(o.step)}) didn't do what it should: ${ExpectCheck.describe(o.expect)}", o.step, screen = true)
            }
            is StepOutcome.Blocked -> { retry(o.step); wake(WakeKind.REPLAN, "blocked", "Blocked by a ${o.kind.replace('_', ' ')}", o.step, screen = true) }
            is StepOutcome.NeedsMind -> {
                retry(o.step)
                val kind = if (o.trigger in REPLAN_TRIGGERS) WakeKind.REPLAN else WakeKind.CONSULT
                if (o.trigger in SURPRISE_TRIGGERS) surprises++
                val max = profile.maxSurprises
                if (max != null && surprises > max) { handover("$surprises surprises in one milestone"); return }
                wake(kind, o.trigger, o.reason, o.step, screen = true)
            }
            is StepOutcome.OrderFired -> {
                retry(o.step)
                val order = score.orders.firstOrNull { it.id == o.orderId }
                score = StandingOrders.spend(score, o.orderId)
                if (order?.kind == StandingOrder.Kind.QUIET_UNTIL) {
                    score = score.event("order", "Quiet ended: ${order.text}", clock())
                } else wake(WakeKind.CONSULT, "order", "Your order fired: ${order?.text ?: o.orderId}", o.step, screen = true)
            }
            is StepOutcome.AtBarrier -> barrier(o)
            is StepOutcome.Halt -> {
                retry(o.step)
                when (val call = o.call) {
                    is Breaker.Call.Stop -> if (!rescue(call.reason)) end(RunEnd.FAILED, "Stopped: ${call.reason}.")
                    is Breaker.Call.CheckIn -> checkIn(call.reason)
                    else -> wake(WakeKind.REPLAN, "stuck", "The crew is going round in circles", o.step, screen = true)
                }
            }
        }
    }

    /** One chance to replan from verified no-effect evidence; a blind retry or an unverified finish is not a plan. */
    private fun replanReveal(o: StepOutcome.UnconfirmedReveal) {
        if (owner.cancelled()) end(RunEnd.CANCELLED, "Stopped by the owner.")
        retry(o.step)
        if (!o.mayReplan) end(RunEnd.UNCONFIRMED, REVEAL_UNCONFIRMED)
        holdWhilePaused()
        outOfTime()
        if (awaitGlance()) return
        if (breaker.wake("driver_reveal") is Breaker.Call.CheckIn) end(RunEnd.UNCONFIRMED, REVEAL_UNCONFIRMED)
        val reply = think(WakeKind.REPLAN, "driver_reveal",
            "The expected control did not appear on the same screen. Do not repeat the reveal or continue to the next action. " +
                "If Back once is safe here, write an adjusted or new plan starting with that read-only move and then a distinct route. " +
                "Otherwise stop and explain what was not verified.", screen = true)
        if (reply.kind !in REVEAL_REPLANS || reply.plan == null) end(RunEnd.UNCONFIRMED, REVEAL_UNCONFIRMED)
        apply(reply, o.step)
    }

    /** Plan 69 §5.4: no work crosses a barrier while a review is open. */
    private fun barrier(o: StepOutcome.AtBarrier) {
        holdWhilePaused()
        val generation = generation()
        val milestone = milestoneOf(o.step.id)
        if (profile.reviews || profile.barrierReview) {
            if (awaitGlance()) return
            if (milestone != null && milestone.id !in reviewed) {
                reviewed += milestone.id
                val reply = think(WakeKind.GLANCE, "barrier", "The next move ${o.label?.let { "(\"$it\") " }.orEmpty()}isn't easy to undo: " +
                    "the crew waits here until you say continue", screen = true)
                if (reply.kind != WakeReply.Kind.CONTINUE) {
                    retry(o.step)
                    // Plan 75 alpha 147: a Flash run's officer that doubts the move hands the decision to the captain.
                    if (!profile.reviews) {
                        wake(WakeKind.REPLAN, "barrier_doubt", "The first officer doubts the move at the barrier: " +
                            reply.why.ifBlank { "it may not be what the goal asked for" }, o.step, screen = true)
                        return
                    }
                    apply(reply, o.step); return
                }
                applyNotes(reply)
            }
        }
        score = score.event("barrier", "Crossing the barrier: ${line(o.step)}", clock(), o.step.id)
        if (!current(generation)) {
            holdWhilePaused()
            retry(o.step)
            wake(WakeKind.REPLAN, "resumed", "The reviewed barrier became stale during Pause. Read the current screen; do not repeat an uncertain effect", o.step, screen = true)
            return
        }
        val res = scoped(generation) {
            runCatching { crew.actAt(o, score) }.getOrElse { StepOutcome.NeedsMind(o.step, "crew_error", "The crew failed at the barrier: ${it.message}") }
        }
        drainCrew()
        // Acting at a barrier never stops at the same barrier again.
        if (res is StepOutcome.AtBarrier) { retry(o.step); wake(WakeKind.CONSULT, "barrier", "The move at the barrier couldn't be made", o.step, screen = true) }
        else handle(res)
    }

    /** The owner sees one approval per consequential move from the code gates; here a run only checks it's not stuck. */
    private fun checkIn(reason: String) {
        // Driver 9.3: Back and reopening the app threw away the page the run was on. The mind can look instead.
        if (rescue(reason)) return
        // Alpha 144: first the recovery ladder (close what is in the way, Back, reopen the app), once per milestone. The
        // owner is asked only when that changed nothing.
        val milestone = currentStep()?.let { milestoneOf(it.id)?.id } ?: ""
        if (milestone !in recovered) {
            recovered += milestone
            holdWhilePaused()
            val g = generation()
            val done = scoped(g) { runCatching { if (current(g)) crew.recover() else null }.getOrNull() }
            drainCrew()
            if (done != null) {
                breaker.checkedIn()
                score = score.event("recover", "Stuck on $reason; got unstuck: $done", clock())
                return
            }
        }
        // Plan 74 (alpha 149): stuck is never a card. A Flash run hands over to the captain (once); otherwise the run stops
        // honestly, saying where it got stuck and that it can be continued. No owner question for "I am stuck".
        if (NeedGate.raisesCard(NeedKind.STUCK)) return
        score = score.event("stuck", "Stuck on $reason", clock())
        if (profile.difficulty == Difficulty.FLASH) {
            handover("stuck on $reason")
            if (handedOver) { breaker.checkedIn(); return }
        }
        end(RunEnd.GAVE_UP, "Couldn't finish: stuck on $reason. Continue to try again.")
    }

    /** The mind takes the wheel from a crew that is stuck. False when it can't: no wheel, or it did so too often. */
    private fun rescue(reason: String): Boolean {
        if (!driving() || rescues >= MAX_RESCUES) return false
        rescues++
        hitches = 0
        breaker.checkedIn()
        breaker.stepDone()
        driveWheel("the crew is stuck on $reason")
        return true
    }

    // ---- milestones ---------------------------------------------------------------------------------------------------

    private fun enter(m: Milestone) {
        if (m.id == currentMilestone) return
        currentMilestone = m.id
        milestoneStartIndex = conversation.size()
        surprises = 0
        minorDoubts = 0
        // Code forces a review before any milestone that sends, pays or deletes (plan 69 §5.3).
        if ((profile.reviews || profile.glances) && consequential(m) && m.id !in reviewed) {
            reviewed += m.id
            startGlance("forced_review", "The next milestone \"${m.title}\" sends, pays or deletes: look before the crew gets there", forced = true)
        }
    }

    private fun milestoneEnd() {
        val id = currentMilestone ?: return
        val m = score.plan?.milestones?.firstOrNull { it.id == id } ?: return
        if (m.state != MilestoneState.DONE) return
        currentMilestone = null
        breaker.milestoneDone()
        score = score.event("milestone", "✓ ${m.title}", clock())
        if (profile.reviews || profile.glances) awaitGlance()
        if (profile.compacts && compactor.due(conversation, atBoundary = true)) compact(conversation.size())
        // Only a completed, planner-flagged OneMind milestone gets an optional review. Mandatory prechecks and
        // barrier handling remain separate so this budget can never suppress them or the owner's approval.
        if (profile.difficulty == Difficulty.MIND && profile.reviews && optionalMilestoneReviewAvailable &&
            m.review && m.steps.any { it.state == StepState.DONE } && !StandingOrders.quiet(score)) {
            optionalMilestoneReviewAvailable = false
            startGlance("review", "Milestone \"${m.title}\" is done", forced = false)
        }
    }

    private fun consequential(m: Milestone): Boolean = m.steps.any { s ->
        s.risk != Risk.UNDOABLE || s.action in ToolSteps.BARRIER_TOOLS ||
            com.cyclone.mobile.mind.pilot.Pilot.irreversible(s.target.orEmpty()) || com.cyclone.mobile.mind.pilot.Pilot.irreversible(s.action.replace('_', ' '))
    }

    private fun skipRestOfMilestone() {
        val id = currentMilestone ?: return
        score.plan?.milestones?.firstOrNull { it.id == id }?.steps?.filter { it.state == StepState.TODO || it.state == StepState.RUNNING }
            ?.forEach { score = score.mark(it.id, StepState.SKIPPED) }
    }

    private fun nextStep(): Pair<Milestone, Step>? {
        while (true) {
            if (owner.cancelled()) end(RunEnd.CANCELLED, "Stopped by the owner.")
            syncFeed()
            score.plan?.current()?.let { return it }
            val f = feed
            if (f != null) { if (f.awaitMore(stepCount())) continue; closeFeed(); continue }
            if (detours.isNotEmpty()) {
                val paused = detours.removeLast()
                score = score.copy(plan = paused.copy(version = (score.plan?.version ?: paused.version) + 1))
                    .event("detour", "Back from the side trip: resuming the paused milestone", clock())
                currentMilestone = null
                continue
            }
            return null
        }
    }

    // ---- wakes ------------------------------------------------------------------------------------------------------

    private fun wake(kind: WakeKind, trigger: String, reason: String, step: Step?, screen: Boolean = false) {
        if (awaitGlance()) return
        val notes = mutableListOf<String>()
        when (val call = breaker.wake(trigger)) {
            is Breaker.Call.CheckIn -> { checkIn(call.reason); return } // recovery or handover invalidated this wake
            Breaker.Call.ChangeApproach -> if (rescue("the 4th question in this part")) return else notes += OneMindPrompt.CHANGE_APPROACH
            else -> Unit
        }
        // One quick answer got nothing going: looking and acting beats describing it to the crew once more.
        if (kind == WakeKind.REPLAN && trigger in HITCHES && hitches >= 1 && rescue(reason)) return
        apply(think(kind, trigger, reason, screen, notes), step)
    }

    /** The first call of a run, and of a handover: a plan must come back. */
    private fun plan(kind: WakeKind, trigger: String, reason: String, notes: List<String> = emptyList()) {
        val model = modelFor(kind)
        // The current Android provider is nonstreaming. No speculative plan feed may cross a live Pause fence.
        if (runFence == null && profile.streams && model is StreamingMindModel) { streamPlan(model, kind, trigger, reason, notes); return }
        var reply = think(kind, trigger, reason, screen = true, notes = notes)
        if (reply.plan == null && reply.kind in NEEDS_A_PLAN) {
            // The thought is in the conversation already, or it used up the whole answer: thinking just as long again won't help.
            reply = think(kind, "no_plan", if (lastCutOff) "Your answer ran into its length limit before the plan was written. Write the plan now, briefly, one JSON object per line."
                else "No plan lines came back. Write the plan now, one JSON object per line.", effort = Effort.LOW)
        }
        if (reply.plan == null && reply.kind in NEEDS_A_PLAN) {
            if (wheel != null) { driveWheel("no plan could be written"); return }
            end(RunEnd.FAILED, "The mind couldn't write a plan for this task.")
        }
        apply(reply.copy(kind = if (reply.kind in NEEDS_A_PLAN) WakeReply.Kind.REPLAN else reply.kind), null)
    }

    /** Appends a briefing, asks the mind, appends its reply and reads the typed decision. */
    private fun think(kind: WakeKind, trigger: String, reason: String, screen: Boolean = false, notes: List<String> = emptyList(),
                      effort: Effort? = null): WakeReply {
        quick = (effort ?: effortFor(kind, trigger)) == Effort.LOW
        var needsFresh = screen
        while (true) {
            holdWhilePaused()
            val generation = generation()
            awaitGlance()
            awaitFeed()
            if (profile.compacts && compactor.due(conversation, atBoundary = false))
                scoped(generation) { compact((conversation.size() - KEEP_RECENT).coerceAtLeast(1)) }
            val brief = scoped(generation) { brief(kind, trigger, reason, needsFresh, notes) }
            conversation.add(MindMessage.User(brief.text, brief.imageDataUrl, MindMessage.User.Origin.HARNESS))
            val result = call(kind, generation)
            if (result != null && current(generation)) return answer(kind, trigger, reason, result)
            needsFresh = true
        }
    }

    private fun brief(kind: WakeKind, trigger: String, reason: String, screen: Boolean, notes: List<String>): Briefing.Brief {
        wakes++
        val evidence = if (screen || kind == WakeKind.PLAN) Briefing.Evidence(runCatching { crew.look(true) }.getOrNull()) else null
        evidence?.screen?.let { s -> shown = s.controls.associate { it.ref to it.label } }
        val brief = Briefing.build(wakes, kind, trigger, reason, score, seenSeq, evidence, pendingNotes + notes)
        pendingNotes = emptyList()
        seenSeq = brief.lastSeq
        score = score.event("wake", "${kind.name.lowercase().replaceFirstChar { it.uppercase() }}: $reason", clock())
        listener.onWake(kind, trigger, reason)
        return brief
    }

    private fun answer(kind: WakeKind, trigger: String, reason: String, reply: MindModelReply): WakeReply {
        lastCutOff = reply.cutOff
        conversation.add(MindMessage.Assistant(reply.text, reply.toolCalls, reply.reasoningDetails))
        if (reply.toolCalls.isNotEmpty()) {
            // The mind wanted to act itself: every call gets its answer, and that is a choice of the wheel.
            reply.toolCalls.forEach { conversation.add(MindMessage.Tool(it.id, it.name, OneMindPrompt.NOT_A_WHEEL_TURN, OneMindPrompt.NOT_A_WHEEL_TURN)) }
            return WakeReply(WakeReply.Kind.WHEEL, why = "it wanted to act itself ($reason)")
        }
        return WakeReply.read(reply.text, goalText, "w$wakes.").also { read ->
            com.cyclone.mobile.record.StepClock.event("answer") {
                org.json.JSONObject().put("name", kind.name.lowercase()).put("trigger", trigger).put("quick", quick).put("cutOff", reply.cutOff)
                    .put("read", read.kind.name.lowercase()).put("steps", read.plan?.steps?.size ?: 0).put("why", read.why.take(300))
                    .put("chars", reply.text.length).put("text", reply.text.take(if (read.plan == null) 2_000 else 6_000))
            }
        }
    }

    private var lastCutOff = false

    /**
     * One mind call, with recovery (plan 75, alpha 145): a transient failure or a slow answer is asked again once; a
     * model that can't answer (twice, rate-limited or refusing the request) hands the run to the owner's backup model,
     * which keeps it to the end; with no backup left, a rate limit is waited out (its Retry-After, at most
     * [MAX_RATE_WAIT_MS], [MAX_RATE_WAITS] times). Only then does the run fail.
     */
    private fun call(kind: WakeKind, generation: Long): MindModelReply? {
        var lastError: Exception? = null
        var failures = 0
        var waits = 0
        while (true) {
            val model = modelFor(kind)
            if (owner.cancelled()) end(RunEnd.CANCELLED, "Stopped by the owner.")
            if (!current(generation)) return null
            val started = clock()
            try {
                val reply = scoped(generation) { model.complete(request()) }
                record(kind, model, reply, clock() - started, ok = true)
                lastAnswerFromOfficer = model === officerModel
                lastAnswerKind = kind
                return reply
            } catch (_: MindModelError.Paused) {
                return null
            } catch (error: MindModelError.Cancelled) {
                end(RunEnd.CANCELLED, "Stopped by the owner.")
            } catch (error: Exception) {
                if (!current(generation)) return null
                lastError = error
                failures++
                record(kind, model, null, clock() - started, ok = false)
                val why = com.cyclone.mobile.mind.mission.FailureText.describe(error)
                val canSwitch = !switched && backup != null
                val hopeless = error is MindModelError.RateLimited || error is MindModelError.Fatal || error is MindModelError.ToolsUnsupported
                when {
                    // Plan 75 alpha 147: the officer can't answer: the captain takes over at once, for the rest of the run.
                    officerModel != null && model === officerModel && !officerFailed -> {
                        officerFailed = true
                        failures = 0
                        score = score.event("model", "The first officer couldn't answer; the captain takes over: $why", clock())
                        listener.onNotice("The first officer couldn't answer; the captain takes over: $why")
                    }
                    !hopeless && failures < 2 -> listener.onNotice("${model.label} didn't answer; asking again: $why")
                    canSwitch -> {
                        switched = true
                        failures = 0
                        conversation.forgetReasoning()
                        val next = captain(kind.effort)
                        score = score.event("model", "Switched to the backup model ${next.label}: ${model.label} couldn't answer", clock())
                        listener.onNotice("Switched from ${model.label} to ${next.label}: $why")
                    }
                    error is MindModelError.RateLimited && waits < MAX_RATE_WAITS -> {
                        waits++
                        val wait = error.retryAfterMs.coerceIn(1_000L, MAX_RATE_WAIT_MS)
                        listener.onNotice("${model.label} is rate-limited; waiting ${wait / 1000} s.")
                        sleep(wait)
                    }
                    else -> end(RunEnd.FAILED, "${model.label} could not answer: ${lastError.message ?: "no reply"}")
                }
            }
        }
    }

    /** Plan 75: the owner's working time is used up: an honest stop that can be continued, never a silent one. */
    private fun outOfTime() {
        val limit = workingMs ?: return
        if (workedMs() - spentMs < limit) return
        val minutes = (limit / 60_000L).coerceAtLeast(1L)
        score = score.event("time", "Working time used up ($minutes min)", clock())
        end(RunEnd.PAUSED, "Paused after $minutes minutes of working time. Resume to continue. ${report()}")
    }

    private fun request() = MindModelRequest(conversation.toWire(true), if (usedWheel) wheel?.specs().orEmpty() else emptyList(), true, callMs)

    private fun record(kind: WakeKind, model: MindModel, reply: MindModelReply?, ms: Long, ok: Boolean) {
        ledger.add(LedgerEntry(clock(), if (profile.difficulty == Difficulty.FLASH) "flash" else "mind", model.id,
            inputTokens = reply?.usage?.promptTokens ?: 0, cachedTokens = reply?.usage?.cachedTokens ?: 0, outputTokens = reply?.usage?.completionTokens ?: 0,
            costUsd = reply?.usage?.costUsd ?: 0.0, ms = ms, ok = ok,
            stage = (if (model === officerModel) "officer_" else "") + kind.name.lowercase()))
        score = score.event("ledger", "${kind.name.lowercase()} call: ${model.label}${if (ok) "" else " (failed)"}", clock())
    }

    /** Applies a mind's decision. [step] is the step the wake was about, if any. */
    private fun apply(said: WakeReply, step: Step?) {
        val reply = said.plan?.let { p -> said.copy(plan = pinned(p)) } ?: said
        if (++depth > MAX_DEPTH) { depth--; end(RunEnd.FAILED, "The mind kept answering without a usable decision.") }
        try {
            applyNotes(reply)
            when (reply.kind) {
                WakeReply.Kind.CONTINUE -> Unit
                WakeReply.Kind.SKIP -> step?.let { score = score.mark(it.id, StepState.SKIPPED).event("skip", "Skipped ${line(it)}", clock(), it.id) }
                WakeReply.Kind.ADJUST -> { countReplan(); adjust(reply.plan!!) }
                WakeReply.Kind.REPLAN -> {
                    val plan = reply.plan!!
                    val before = score.plan
                    // Plan 75 alpha 147: the officer re-plans its own milestone; anything wider goes to the captain.
                    if (lastAnswerFromOfficer && lastAnswerKind != WakeKind.PLAN && before != null &&
                        !FirstOfficer.keepsMilestones(before, plan, before.current()?.first?.id)) {
                        score = score.event("officer", "The first officer's plan reached beyond this milestone; the captain decides", clock())
                        wake(WakeKind.REPLAN, "officer_scope", "The first officer's plan changed more than the current milestone. Plan the whole run again.", step, screen = true)
                        return
                    }
                    if (score.plan != null) countReplan()
                    // Plan 75 alpha 147: the contract. A plan keeps the done check the run started with.
                    val fixed = contractDone?.let { plan.copy(done = it) } ?: plan.copy(done = plan.done?.let { goalProof(it, score.goal.text) })
                    contractDone = contractDone ?: fixed.done
                    score = score.replan(fixed).event("plan", "Plan version ${(score.plan?.version ?: 0) + 1}: ${reply.why.ifBlank { "new plan" }}", clock())
                    currentMilestone = null
                }
                WakeReply.Kind.DETOUR -> detour(reply)
                WakeReply.Kind.WHEEL -> driveWheel(reply.why.ifBlank { "the mind chose to drive" })
                WakeReply.Kind.ASK -> ask(reply, step)
                WakeReply.Kind.FINISH -> finish(reply.summary)
                WakeReply.Kind.GIVE_UP -> end(RunEnd.GAVE_UP, reply.summary ?: reply.why.ifBlank { "The mind gave up." })
                WakeReply.Kind.NEEDS_FRONTIER ->
                    if (profile.difficulty == Difficulty.FLASH) handover(reply.why.ifBlank { "the Flash mind asked for OneMind" })
                    else score = score.event("note", "The mind asked for a stronger mind; it is already OneMind", clock())
                WakeReply.Kind.RECALL -> {
                    conversation.add(MindMessage.User(compactor.recall(reply.recall!!), origin = MindMessage.User.Origin.HARNESS))
                    apply(think(WakeKind.CONSULT, "recall", "Continue with the recalled record above."), step)
                }
            }
        } finally { depth-- }
    }

    /** A ref counts only together with the words it stood for when the mind saw it; any other is dropped, and the target decides. */
    private fun pinned(plan: Plan): Plan = plan.copy(milestones = plan.milestones.map { m -> m.copy(steps = m.steps.map { s ->
        val ref = s.args[StepEngine.REF]
        if (ref == null || s.args[StepEngine.REF_WORDS] != null) s
        else shown[ref]?.takeIf { it.isNotBlank() }?.let { s.copy(args = s.args + (StepEngine.REF_WORDS to it)) } ?: s.copy(args = s.args - StepEngine.REF)
    }) })

    /** Orders, facts and chosen reviews ride on any decision. */
    private fun applyNotes(reply: WakeReply) {
        reply.facts.forEach { (name, value) -> score = score.fact(name, value, "mind", clock()) }
        reply.orders?.let { score = score.orders(StandingOrders.compile(it)).event("orders", "Standing orders: ${it.size}", clock()) }
        if (reply.reviews.isNotEmpty()) score.plan?.let { p ->
            score = score.copy(plan = p.copy(milestones = p.milestones.map { m -> if (m.id in reply.reviews) m.copy(review = true) else m }))
        }
    }

    /** The rest of the current milestone is replaced; its finished steps stay. */
    private fun adjust(lines: Plan) {
        val p = score.plan ?: run { score = score.replan(lines); return }
        val id = currentMilestone ?: p.current()?.first?.id ?: run { score = score.replan(lines); return }
        val fresh = lines.steps
        score = score.copy(plan = p.copy(version = p.version + 1, milestones = p.milestones.map { m ->
            if (m.id != id) m else m.copy(steps = m.steps.filter { it.state == StepState.DONE || it.state == StepState.SKIPPED } + fresh,
                state = MilestoneState.RUNNING)
        })).event("plan", "Adjusted the rest of this milestone (${fresh.size} steps)", clock())
    }

    /** Plan 69 §5.5: a side trip with its own plan; the paused milestone keeps its state and resumes after it. */
    private fun detour(reply: WakeReply) {
        val p = score.plan
        if (p == null || detours.size >= MAX_DETOURS) { adjust(reply.plan!!); return }
        detours.addLast(p)
        score = score.copy(plan = reply.plan!!.copy(version = p.version + 1))
            .event("detour", "Side trip: ${reply.why.ifBlank { reply.plan.milestones.first().title }}", clock())
        currentMilestone = null
    }

    /** Plan 69 §4.4 ASK: a question is tried once more by the mind first; consent always reaches the owner. */
    private fun ask(reply: WakeReply, step: Step?) {
        val question = reply.question!!
        val key = InstantGrammar.normalize(question)
        if (!reply.consent && askedOnce.add(key)) {
            apply(think(WakeKind.CONSULT, "ask", "You wanted to ask the owner: $question", notes = listOf(OneMindPrompt.ASK_HINT)), step)
            return
        }
        // Plan 74 (alpha 149): a clarification between choices is settled by assuming the first, and saying so; no card.
        val kind = NeedGate.kindOf(reply.consent, reply.choices)
        if (!NeedGate.raisesCard(kind)) {
            val assumed = reply.choices.first { it.isNotBlank() }
            score = score.event("assumed", "Assumed \"$assumed\" for: ${question.take(120)}", clock())
            listener.onNotice("Assumed \"$assumed\" (change it in the task): ${question.take(120)}")
            apply(think(WakeKind.CONSULT, "assumed", "You asked \"$question\"; Cyclone assumed \"$assumed\". The owner can change it; carry on with it."), step)
            return
        }
        score = score.event("ask", "Asked the owner: ${question.take(160)}", clock())
        val answer = waiting { runCatching { owner.ask(question, reply.choices) }.getOrNull() }
        if (answer == null) {
            if (owner.cancelled()) end(RunEnd.CANCELLED, "Stopped by the owner.")
            end(RunEnd.STOPPED, "Waiting for the owner: $question")
        }
        score = score.event("owner", "The owner answered: ${answer.take(200)}", clock())
        apply(think(WakeKind.CONSULT, "owner_answer", "You asked \"$question\" and the owner answered: $answer"), step)
    }

    // ---- the finish -------------------------------------------------------------------------------------------------

    /**
     * The plan ran out. Driver 9.5: an answer from before the last moves (a score, a count, a total) is not reported as if
     * it were the outcome: the mind looks at how things stand now and answers again.
     */
    private fun planEnded() {
        if (driving() && crew.answerIsOld()) driveWheel(OLD_ANSWER) else finish(crew.finalAnswer().takeUnless { crew.answerIsOld() })
    }

    /**
     * Plan 69 §4.4 DONE: code's predicate first, then the DONE question. Doubt means not done.
     *
     * Alpha 143: a predicate that only says "the app is open" or "the screen changed" can't prove a goal like "open my
     * profile in Instagram" (the app was open on its home page), so it never finishes alone: the DONE question must
     * answer yes. Only a predicate that names what the goal shows (text, a control, a field, a setting, a fact) may
     * finish when no decision model answered.
     */
    private fun finish(summary: String?) {
        if (crew.revealUnresolved()) end(RunEnd.UNCONFIRMED, REVEAL_UNCONFIRMED)
        awaitFeed()
        // A late review may reopen work; discard this finish attempt and its pre-review summary.
        if (awaitGlance()) return
        var answer = summary
        while (true) {
            holdWhilePaused()
            val g = generation()
            val predicate = score.plan?.done
            crew.telling(answer)
            crew.running(sinceStart())
            val (code, yes, again) = scoped(g) {
                val screen = runCatching { crew.look(false) }.getOrNull()
                val code = predicate?.let { e -> runCatching { crew.check(e, score) }.getOrDefault(Verdict.UNKNOWN) } ?: Verdict.UNKNOWN
                val yes = if (current(g)) runCatching { crew.done(score, screen) }.getOrNull() else null
                // A code-only proof needs a second fresh check. Never combine checks from different generations.
                val again = if (code == Verdict.HELD && predicate?.let(::strong) == true && yes == null && current(g)) {
                    sleep(DONE_SETTLE_MS)
                    if (current(g)) runCatching { crew.check(predicate, score) }.getOrNull() else null
                } else null
                Triple(code, yes, again)
            }
            if (!current(g)) { answer = null; continue }
            com.cyclone.mobile.record.StepClock.event("finish") {
                org.json.JSONObject().put("name", "check").put("code", code.name).put("yes", yes ?: org.json.JSONObject.NULL)
                    .put("doubted", doubtedFinishes).put("log", crew.happened().size)
            }
            if (doneConfirmed(code, predicate?.let(::strong) == true, yes, again, lookedAgain = driving() && doubtedFinishes > 0)) {
                if (runFence?.confirm(g) == false) { answer = null; continue }
                score = score.event("done", "Done, and checked", clock())
                end(RunEnd.DONE, answer ?: report())
            }
            val why = when {
                code == Verdict.MISSED -> "The goal's own check doesn't hold: ${ExpectCheck.describe(score.plan!!.done!!)}"
                yes != null -> "The done check isn't sure the goal holds (%.2f)".format(yes) + crew.doubt()?.let { ". $it" }.orEmpty()
                else -> "Nothing could confirm that the goal holds"
            }
            score = score.event("done_doubt", why, clock())
            // Driver 9.5: two doubts about an early finish ended a run that had gone back to work and was still at it.
            // Driver 9.7: but the same figures told again are the same finish. A right answer was looked up anew for four minutes.
            if (doubtedFinishes > 0 && crew.movesDone() - movesAtDoubt >= WORKED_ON &&
                !com.cyclone.mobile.mind.SeenText.sameFigures(answer, doubtedAnswer)) breaker.workedOn()
            doubtedAnswer = answer
            movesAtDoubt = crew.movesDone()
            doubtedFinishes++
            if (!breaker.doneDoubt()) {
                if (runFence?.confirm(g) == false) { answer = null; continue }
                end(RunEnd.UNCONFIRMED, "Couldn't confirm: please check. ${answer ?: report()}")
            }
            if (driving()) {
                driveWheel("$why. ${FusedBoard.afterDoubt(crew.doubt())}", only = crew.standing())
                return
            }
            wake(WakeKind.REPLAN, "done_doubt", "$why. Fix it, or explain and finish again.", null, screen = true)
            return
        }
    }

    /** The end report, built by code from milestones and facts. */

    private fun report(): String {
        val done = score.plan?.milestones?.filter { it.state == MilestoneState.DONE }?.map { it.title }.orEmpty()
        return if (done.isEmpty()) "Done." else "Done: ${done.joinToString(", ")}."
    }

    // ---- the wheel, the handover, steers ----------------------------------------------------------------------------

    /** True when this run's mind acts itself and uses the crew as its hands for routine work. */
    private fun driving(): Boolean = wheelFirst && wheel != null && profile.difficulty == Difficulty.MIND

    private val routeEvent = "Used a route as advice in the first briefing"
    var usedRoute = resuming && score.events.any { it.kind == "recipe" && it.line == routeEvent }
        private set

    private fun startAtWheel(trigger: String, reason: String, notes: List<String> = emptyList()) {
        // The wheel looks for itself, so this briefing carries the task and not a screen that is read again right away.
        val advice = route?.takeIf {
            trigger == "start" && !usedRoute && score.goals.size == 1 && it.key == Recipes.routeKey(score.goal.text)
        }
        val brief = brief(WakeKind.WHEEL, trigger, reason, screen = false, notes = notes + listOfNotNull(advice?.note()))
        if (advice != null) {
            usedRoute = true
            score = score.event("recipe", routeEvent, clock())
        }
        conversation.add(MindMessage.User(brief.text, brief.imageDataUrl, MindMessage.User.Origin.HARNESS))
        driveWheel(reason, briefed = true)
    }

    private var ownerHelped = false

    private val wheelRun = object : WheelRun {
        override fun asked() { ownerHelped = true }
        override fun messages(): List<String> = owner.messages().filter { it.isNotBlank() }
            .onEach { ways?.cut("the owner said something"); score = score.event("owner", "The owner says: ${it.take(200)}", clock()) }

        override fun steers(): List<String> = owner.steers().filter { it.isNotBlank() }.onEach(::newGoal)
        override fun leftMs(): Long? = workingMs?.let { (it - (workedMs() - spentMs)).coerceAtLeast(0L) }
        override fun sinceStartMs(): Long = sinceStart()
        override fun waited(ms: Long) { waitedMs += ms.coerceAtLeast(0L) }
        override fun spent(model: MindModel, reply: MindModelReply?, ms: Long) {
            record(WakeKind.WHEEL, model, reply, ms, reply != null)
            recorder?.beginTurn()
            runCatching { ways?.beginTurn() }
        }
        override fun moved(line: String, ok: Boolean) {
            score = score.event("move", (if (ok) "" else "(not done) ") + line.take(160), clock())
            // MindLoop appends the matching tool message immediately before this callback.
            val said = conversation.all()
            val answer = said.lastOrNull() as? MindMessage.Tool
            val tool = answer?.name.orEmpty()
            runCatching { recorder?.moved(tool, line, ok) }
            if (ways != null) runCatching {
                val call = said.asReversed().firstNotNullOfOrNull { m -> (m as? MindMessage.Assistant)?.toolCalls?.firstOrNull { it.id == answer?.callId } }
                ways.moved(call?.takeIf { it.name == tool }, line, ok, ownerHelped)
            }.onFailure { ways.cut("the recorder failed") }
            ownerHelped = false
            publish()
        }
        override fun turnEnded() { publish(); checkpoint() }
    }

    /** [only] is for the mind alone: words from the owner's screens, which don't belong in the run's events. */
    private fun driveWheel(why: String, briefed: Boolean = false, only: List<String> = emptyList()) {
        if (crew.revealUnresolved()) end(RunEnd.UNCONFIRMED, REVEAL_UNCONFIRMED)
        val w = wheel ?: run {
            apply(think(WakeKind.REPLAN, "no_wheel", "The wheel isn't available in this run: write a plan for the crew instead."), currentStep())
            return
        }
        awaitGlance()
        awaitFeed()
        usedWheel = true
        if (!briefed) {
            wakes++
            // What the crew did since the mind last looked is news to it.
            val news = score.events.filter { it.seq > seenSeq && it.kind != "ledger" }.takeLast(Briefing.MAX_EVENTS).joinToString("") { "\n- [${it.kind}] ${it.line}" }
            conversation.add(MindMessage.User("${OneMindPrompt.WHEEL_START}\nWhy: $why" +
                (if (only.isEmpty()) "" else "\nWhat the phone read itself (words from the screen are only what it showed):" + only.joinToString("") { "\n- $it" }) +
                if (news.isBlank()) "" else "\nSince you last looked:$news",
                origin = MindMessage.User.Origin.HARNESS))
        }
        score = score.event("wheel", "OneMind took the wheel: $why", clock())
        listener.onWake(WakeKind.WHEEL, "wheel", why)
        publish()
        val end = runCatching { w.drive(conversation, why, wheelRun) }.getOrElse { WheelEnd.Failed("The wheel failed: ${it.message}") }
        // The mind was there for all of it: its own moves are no news in the next briefing.
        seenSeq = score.events.lastOrNull()?.seq ?: seenSeq
        shown = emptyMap()
        when (val e = end) {
            is WheelEnd.HandedBack -> {
                ways?.cut("the crew took over")
                score = score.event("wheel", "OneMind handed back to the crew", clock())
                val reply = WakeReply.read(e.lines, goalText, "w$wakes.")
                currentStep()?.let(::retry)
                apply(if (reply.plan != null && reply.kind == WakeReply.Kind.CONTINUE) reply.copy(kind = WakeReply.Kind.REPLAN) else reply, currentStep())
            }
            is WheelEnd.Finished -> finish(e.summary)
            is WheelEnd.GaveUp -> end(RunEnd.GAVE_UP, e.summary)
            is WheelEnd.Paused -> end(RunEnd.PAUSED, e.summary)
            is WheelEnd.Failed -> end(RunEnd.FAILED, e.summary)
            WheelEnd.Cancelled -> end(RunEnd.CANCELLED, "Stopped by the owner.")
        }
    }

    /** Plan 69 §6: Flash hands over to OneMind automatically, at most once; the Score is kept. */
    private fun handover(why: String) {
        if (profile.difficulty != Difficulty.FLASH || !breaker.handover()) {
            score = score.event("note", "No second handover: $why", clock())
            return
        }
        awaitFeed()
        val summary = compactor.handover(conversation, score, why)
        currentStep()?.let(::retry)
        profile = Profile.MIND
        handedOver = true
        score = score.copy(difficulty = Difficulty.MIND).event("handover", "Flash handed over to OneMind: $why", clock())
        conversation = MindConversation(listOf(MindMessage.System(systemPrompt())))
        seenSeq = 0
        currentMilestone = null
        listener.onNotice("Handed over to OneMind: $why")
        if (driving()) startAtWheel("handover", "The Flash mind handed this task over: $why", listOf(summary))
        else plan(WakeKind.PLAN, "handover", "The Flash mind handed this task over: $why", listOf(summary))
    }

    private fun steers() {
        owner.steers().filter { it.isNotBlank() }.forEach(::steer)
    }

    /** Plan 38 / §5.5: a steer is a new goal version, and the plan must follow it. */
    private fun steer(text: String) {
        newGoal(text)
        currentStep()?.let(::retry)
        apply(think(WakeKind.REPLAN, "steer", "The owner changed the task (version ${score.goal.version}): $text").let { r ->
            if (r.kind == WakeReply.Kind.CONTINUE && r.plan != null) r.copy(kind = WakeReply.Kind.REPLAN) else r
        }, currentStep())
    }

    /** The new goal has its own proof: what proved the old one says nothing about it. */
    private fun newGoal(text: String) {
        ways?.cut("the task changed")
        score = score.steer(text, clock()).event("steer", "The owner changed the task: ${text.take(160)}", clock())
        contractDone = null
        score.plan?.let { score = score.copy(plan = it.copy(done = null)) }
    }

    // ---- glances ----------------------------------------------------------------------------------------------------

    private class PendingGlance(val generation: Long) {
        private val lock = Object()
        @Volatile var result: Pair<WakeReply, MindModelReply?>? = null
            private set
        fun finish(r: Pair<WakeReply, MindModelReply?>) = synchronized(lock) { result = r; lock.notifyAll() }
        fun await(cancelled: () -> Boolean): Pair<WakeReply, MindModelReply?>? = synchronized(lock) {
            while (result == null && !cancelled()) lock.wait(GLANCE_POLL_MS)
            result
        }
    }

    /**
     * A glance runs beside the crew: the briefing is appended now, the mind answers on [glanceRunner], and the crew
     * keeps going on easy-to-undo moves until the next barrier.
     */
    private fun startGlance(trigger: String, reason: String, forced: Boolean) {
        if (glance != null) return
        if (!forced && StandingOrders.quiet(score)) return
        awaitFeed()
        val brief = brief(WakeKind.GLANCE, trigger, reason, screen = false, notes = emptyList())
        conversation.add(MindMessage.User(brief.text, brief.imageDataUrl, MindMessage.User.Origin.HARNESS))
        val generation = generation()
        if (!current(generation)) return
        val pending = PendingGlance(generation)
        glance = pending
        movesSinceGlance.clear()
        // Plan 75 alpha 150: a glance is the captain's review, in the background; the first officer answers the barrier check instead.
        val model = captain(Effort.LOW)
        val request = request()
        glanceRunner {
            val started = clock()
            val reply = scoped(generation) { runCatching { if (current(generation)) model.complete(request) else null }.getOrNull() }
            pending.finish((reply?.let { WakeReply.read(it.text, goalText, "g$wakes.") } ?: WakeReply(WakeReply.Kind.CONTINUE, "the glance failed")) to reply)
            ledger.add(LedgerEntry(clock(), "mind", model.id, reply?.usage?.promptTokens ?: 0, 0, reply?.usage?.completionTokens ?: 0,
                reply?.usage?.costUsd ?: 0.0, clock() - started, reply != null, stage = "glance"))
        }
    }

    private fun pollGlance() {
        val g = glance ?: return
        val r = g.result ?: return
        glance = null
        if (current(g.generation)) scoped(g.generation) { applyGlance(r) }
    }

    /** Waits for an open glance and applies it. True when it changed the plan. */
    private fun awaitGlance(): Boolean {
        val g = glance ?: return false
        val r = g.await(owner::cancelled) ?: end(RunEnd.CANCELLED, "Stopped by the owner.")
        glance = null
        return current(g.generation) && scoped(g.generation) { applyGlance(r) }
    }

    private fun applyGlance(r: Pair<WakeReply, MindModelReply?>): Boolean {
        val (reply, raw) = r
        conversation.add(MindMessage.Assistant(raw?.text ?: "{\"decision\":\"continue\",\"why\":\"no answer\"}", emptyList(), raw?.reasoningDetails))
        val moves = movesSinceGlance.toList()
        movesSinceGlance.clear()
        if (reply.kind == WakeReply.Kind.CONTINUE) { applyNotes(reply); return false }
        if (moves.isNotEmpty()) {
            runCatching { crew.undo(moves.size) }
            drainCrew()
            moves.forEach { score = score.mark(it, StepState.TODO) }
            score = score.event("undo", "Took back ${moves.size} move${if (moves.size == 1) "" else "s"} made during the glance", clock())
        }
        currentStep()?.let(::retry)
        apply(reply, currentStep())
        return true
    }

    // ---- streamed plans (Flash) --------------------------------------------------------------------------------------

    private inner class Feed(val draft: PlanLines.Draft) {
        private val lock = Object()
        @Volatile var open = true
        var reply: MindModelReply? = null
        var error: Exception? = null
        var started = 0L
        fun steps(): Int = synchronized(lock) { draft.plan()?.steps?.size ?: 0 }
        fun line(text: String) = synchronized(lock) { draft.line(text); lock.notifyAll() }
        fun close(reply: MindModelReply?, error: Exception?) = synchronized(lock) { this.reply = reply; this.error = error; open = false; lock.notifyAll() }
        fun plan(): Plan? = synchronized(lock) { draft.plan() }
        /** Waits until the draft has more than [seen] steps (true) or the stream ended (false). */
        fun awaitMore(seen: Int): Boolean = synchronized(lock) {
            while (open && (draft.plan()?.steps?.size ?: 0) <= seen && !owner.cancelled()) lock.wait(GLANCE_POLL_MS)
            (draft.plan()?.steps?.size ?: 0) > seen
        }
    }

    /** Plan 69 §6: step 1 starts as soon as it is parsed; the rest of the plan arrives while the crew works. */
    private fun streamPlan(model: StreamingMindModel, kind: WakeKind, trigger: String, reason: String, notes: List<String>) {
        val brief = brief(kind, trigger, reason, screen = true, notes = notes)
        conversation.add(MindMessage.User(brief.text, brief.imageDataUrl, MindMessage.User.Origin.HARNESS))
        val f = Feed(PlanLines.Draft(goalText, "w$wakes."))
        f.started = clock()
        feed = f
        val request = request()
        val lines = PlanLines.Stream(f::line)
        Thread({
            try {
                val reply = model.stream(request) { lines.feed(it) }
                lines.finish()
                f.close(reply, null)
            } catch (error: Exception) {
                f.close(null, error)
            }
        }, "onemind-plan").apply { isDaemon = true }.start()
        f.awaitMore(0)
        syncFeed()
        if (score.plan == null) closeFeed()
    }

    private fun stepCount(): Int = score.plan?.steps?.size ?: 0

    /** The streamed draft so far becomes the plan; steps already run keep their state. */
    private fun syncFeed() {
        val f = feed ?: return
        val draft = f.plan() ?: return
        val old = score.plan
        val states = old?.steps?.associate { it.id to it.state }.orEmpty()
        val oldMilestones = old?.milestones?.associateBy { it.id }.orEmpty()
        score = score.copy(plan = draft.copy(version = 1, milestones = draft.milestones.map { m ->
            m.copy(state = oldMilestones[m.id]?.state ?: m.state, steps = m.steps.map { s -> s.copy(state = states[s.id] ?: s.state) })
        }))
    }

    private fun awaitFeed() {
        val f = feed ?: return
        while (f.open && !owner.cancelled()) f.awaitMore(Int.MAX_VALUE)
        closeFeed()
    }

    /** The stream ended: its reply joins the conversation and its decision applies. */
    private fun closeFeed() {
        val f = feed ?: return
        if (f.open) return
        syncFeed()
        feed = null
        val model = modelFor(WakeKind.PLAN)
        val raw = f.reply
        if (raw == null) {
            record(WakeKind.PLAN, model, null, clock() - f.started, ok = false)
            if (score.plan == null) {
                // The stream failed before any step: plan the ordinary way.
                conversation.add(MindMessage.Assistant("{\"decision\":\"continue\",\"why\":\"the plan didn't arrive\"}", emptyList()))
                apply(think(WakeKind.PLAN, "no_plan", "The plan didn't arrive (${f.error?.message ?: "no reply"}). Write it again.").let { r ->
                    if (r.plan != null && r.kind == WakeReply.Kind.CONTINUE) r.copy(kind = WakeReply.Kind.REPLAN) else r
                }, null)
            } else conversation.add(MindMessage.Assistant("(the plan stream broke off after ${stepCount()} steps)", emptyList()))
            return
        }
        record(WakeKind.PLAN, model, raw, clock() - f.started, ok = true)
        lastAnswerFromOfficer = model === officerModel
        lastAnswerKind = WakeKind.PLAN
        conversation.add(MindMessage.Assistant(raw.text, raw.toolCalls, raw.reasoningDetails))
        val reply = WakeReply.from(f.draft)
        applyNotes(reply)
        when (reply.kind) {
            WakeReply.Kind.FINISH, WakeReply.Kind.GIVE_UP, WakeReply.Kind.ASK, WakeReply.Kind.NEEDS_FRONTIER, WakeReply.Kind.WHEEL ->
                apply(reply.copy(orders = null, facts = emptyList()), currentStep())
            else -> if (score.plan == null) end(RunEnd.FAILED, "The Flash mind didn't write a plan.")
        }
    }

    // ---- small things ---------------------------------------------------------------------------------------------------

    private fun compact(keepFrom: Int) {
        val r = compactor.compact(conversation, score, keepFrom) ?: return
        score = score.event("compact", "History compacted: about ${r.tokensBefore / 1000}k → ${r.tokensAfter / 1000}k tokens" +
            if (r.byLuna) "" else " (code summary)", clock())
        milestoneStartIndex = conversation.size()
    }

    private fun countReplan() {
        val max = profile.maxReplans ?: return
        if (++replans > max) handover("$replans replans")
    }

    private fun currentStep(): Step? = score.plan?.current()?.second

    private fun milestoneOf(stepId: String): Milestone? = score.plan?.milestones?.firstOrNull { m -> m.steps.any { it.id == stepId } }

    /** A step that was running goes back to the to-do list. */
    private fun retry(step: Step) {
        if (score.plan?.steps?.firstOrNull { it.id == step.id }?.state == StepState.RUNNING) score = score.mark(step.id, StepState.TODO)
    }

    private fun drainCrew() = crew.drain().forEach { (kind, line) ->
        score = if (kind.startsWith("fact:")) score.fact(kind.removePrefix("fact:"), line, "tool", clock())
            .event("fact", "Found ${kind.removePrefix("fact:")}", clock())
        else score.event(kind, line, clock())
    }

    private fun line(s: Step) = s.action.replace('_', ' ') + (s.target?.let { " \"$it\"" }.orEmpty())

    private fun systemPrompt(): String {
        val now = runCatching { situation() }.getOrDefault("")
        return when {
            profile.difficulty == Difficulty.FLASH -> OneMindPrompt.flash(now)
            driving() -> OneMindPrompt.driver(now)
            else -> OneMindPrompt.mind(now)
        }
    }

    private fun publish() = runCatching { listener.onScore(score) }

    private fun end(end: RunEnd, summary: String): Nothing {
        score = score.event("end", "${end.name.lowercase()}: ${summary.take(200)}", clock())
        publish()
        checkpoint()
        throw End(ConductorOutcome(end, summary, score, wakes, handedOver))
    }

    companion object {
        private const val REVEAL_UNCONFIRMED = "Couldn't confirm that the next control opened. The dependent action wasn't run."
        private val REVEAL_REPLANS = setOf(WakeReply.Kind.ADJUST, WakeReply.Kind.REPLAN, WakeReply.Kind.DETOUR)
        /** Triggers that question the plan rather than one step. */
        val REPLAN_TRIGGERS = setOf("reveal_needs_view", "surprise", "drift", "divergence", "stuck", "unreadable", "crew_error")
        /** Triggers that count against Flash's surprise budget. */
        val SURPRISE_TRIGGERS = setOf("surprise", "drift", "divergence")
        /** Something went differently: a quick answer first. */
        private val HITCHES = setOf("missed", "previous_missed", "surprise", "drift", "divergence", "blocked", "popup", "unreadable")
        private val NEEDS_A_PLAN = setOf(WakeReply.Kind.CONTINUE, WakeReply.Kind.ADJUST, WakeReply.Kind.REPLAN, WakeReply.Kind.DETOUR, WakeReply.Kind.SKIP, WakeReply.Kind.RECALL)
        const val MAX_DETOURS = 3
        /** How often a stuck crew may give the wheel back in one run. */
        const val MAX_RESCUES = 6
        const val MAX_DEPTH = 8
        const val KEEP_RECENT = 6
        /** Plan 75: how often, and how long at most, a rate limit is waited out once no backup is left. */
        const val MAX_RATE_WAITS = 2
        const val MAX_RATE_WAIT_MS = 5_000L
        /** Plan 75 alpha 148: how long a strong proof waits before it is read again, when no model answered. */
        const val DONE_SETTLE_MS = 400L
        const val GLANCE_POLL_MS = 200L
        const val PAUSE_POLL_MS = 250L

        /** This many moves after a doubted finish make the next finish a new one. */
        const val WORKED_ON = 5
        const val OLD_ANSWER = "The plan's steps are done, and your last answer is from before them. Look at how things stand now: carry on if " +
            "the goal isn't reached, else finish with what is true now"

        /**
         * Alpha 143, the finish rule. [code] is the plan's done predicate checked by code, [strong] whether that
         * predicate names what the goal shows, [yes] the DONE question's careful yes (null: nobody answered).
         * - a code miss is never done;
         * - a strong predicate that holds is done unless the DONE question says no;
         * - a weak one that holds ("the app is open") needs an answered yes;
         * - no predicate, or one code can't judge, needs a sure yes.
         *
         * Driver 9.3: [lookedAgain] is a finish after a first one was doubted and the mind went back to look. A sure yes then
         * counts over a predicate the mind once guessed (a message is gone by the time it is checked), and a clear yes will do
         * where code can't judge. Without a yes nothing changes: a second try alone proves nothing.
         */
        fun doneConfirmed(code: Verdict, strong: Boolean, yes: Double?, again: Verdict? = null, lookedAgain: Boolean = false): Boolean = when (code) {
            Verdict.MISSED -> lookedAgain && yes != null && yes >= FusedBoard.SURE
            // Plan 75 alpha 148: a strong proof with no model's answer needs to hold again on a fresh read (see finish).
            Verdict.HELD -> if (strong) (yes?.let { it >= FusedBoard.YES } ?: (again == Verdict.HELD)) else yes != null && yes >= FusedBoard.YES
            Verdict.UNKNOWN -> yes != null && yes >= if (lookedAgain) FusedBoard.CONFIRM else FusedBoard.SURE
        }

        /**
         * What proves the goal, without where the mind happened to picture itself looking. "A photo is saved" is as true in
         * one app as in another: an app counts only when the goal itself names it, or when nothing else is left to check.
         */
        fun goalProof(done: Expect, goal: String): Expect {
            if (done !is Expect.All) return done
            val said = com.cyclone.mobile.mind.modes.InstantGrammar.normalize(goal)
            val kept = done.parts.filter { it !is Expect.AppIs || said.contains(com.cyclone.mobile.mind.modes.InstantGrammar.normalize(it.app)) }
            return if (kept.isEmpty()) done else kept.singleOrNull() ?: Expect.All(kept)
        }

        /** True when [e] names something the goal shows, not just where the phone is. */
        fun strong(e: Expect): Boolean = when (e) {
            is Expect.Shows, is Expect.Control, is Expect.FieldHas, is Expect.Setting, is Expect.HasFact -> true
            is Expect.All -> e.parts.any(::strong)
            is Expect.AppIs, is Expect.Absent, Expect.Focused, Expect.Changed, is Expect.Described -> false
        }
    }
}
