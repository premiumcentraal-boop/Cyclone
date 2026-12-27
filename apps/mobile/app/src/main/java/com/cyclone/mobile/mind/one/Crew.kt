package com.cyclone.mobile.mind.one

import com.cyclone.mobile.record.StepClock
import com.cyclone.mobile.decisions.DReply
import com.cyclone.mobile.mind.MindToolCall
import com.cyclone.mobile.mind.MindToolbox
import org.json.JSONObject

/**
 * Plan 69 §4: everything that isn't a mind, as the conductor sees it. It runs one step at a time, acts at a barrier
 * once the conductor allows it, checks a finish, and takes back easy-to-undo moves when a glance disagrees.
 */
interface Crew {
    fun run(step: Step, score: Score): StepOutcome
    fun actAt(barrier: StepOutcome.AtBarrier, score: Score): StepOutcome
    fun look(image: Boolean): StepScreen?
    /** The answer the owner was given when the mission finished, or null. A run that ends with its plan reports it. */
    fun finalAnswer(): String? = null
    /** Driver 9.5: moves were made after that answer, so it no longer tells how things stand. */
    fun answerIsOld(): Boolean = false
    /** Driver 9.5: the moves on the phone so far. */
    fun movesDone(): Int = 0
    /** No new action, automatic recovery or completion after a reveal until its read-only alternate settles. */
    fun revealUnresolved(): Boolean = false
    /** Code's check of a done predicate on the screen now. */
    fun check(expect: Expect, score: Score): Verdict
    /** The DONE question: the careful yes across providers, or null when nobody answered. */
    fun done(score: Score, screen: StepScreen?): Double?
    /** What the last [done] was unsure about, in words. */
    fun doubt(): String? = null
    /** How the amounts in the last judged answer stand among the others the phone read; for the mind only, never for a record. */
    fun standing(): List<String> = emptyList()
    /** What the owner is about to be told, for the next [done]: a goal can ask to be told something. */
    fun telling(answer: String?) = Unit
    /** Driver 9.5: how long the task has been going, for a goal with a time in it. */
    fun running(ms: Long) = Unit
    /** Driver 9.3: what the phone itself logged of this run: each move and what it brought on screen, oldest first. */
    fun happened(): List<String> = emptyList()
    /** Takes back [moves] easy-to-undo moves (Back). */
    fun undo(moves: Int)
    /** What the crew recorded since the last call (kind, line); "fact:<name>" kinds carry a fact's value. */
    fun drain(): List<Pair<String, String>> = emptyList()
    /** Alpha 144: the [Recovery] ladder before a check-in; what it did, or null when nothing helped. */
    fun recover(): String? = null
    /** Plan 75: how the crew's moves were decided so far, for the run record (null: not counted). */
    fun stats(): com.cyclone.mobile.mind.modes.RunRecord.Moves? = null
}

/** The DONE call: one Decisions request answered by every usable provider. */
fun interface DoneBoard { fun ask(request: FusedBoard.Request): List<DReply> }

/** The crew built from the step engine of checkpoint 1. Pure apart from what eyes, boards and hands do. */
class EngineCrew(
    private val eyes: StepEyes,
    board: StepBoard,
    private val doneBoard: DoneBoard,
    private val hands: MindToolbox,
    breaker: Breaker,
    private val settings: SettingReader? = null,
    memory: MoveMemory? = null,
    now: () -> Long = { System.nanoTime() / 1_000_000 },
    driverActive: () -> Boolean = { !Thread.currentThread().isInterrupted },
    settlePause: () -> Unit = { Thread.sleep(65) },
    private val log: () -> List<String> = { emptyList() },
    private val proof: (String) -> List<String> = { emptyList() },
    private val changes: () -> List<String> = { emptyList() },
    private val readItself: (String) -> Boolean = { false },
) : Crew {
    override fun happened(): List<String> = runCatching(log).getOrDefault(emptyList())

    private val recorded = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, String>>()
    private val engine = StepEngine(eyes, board, hands, breaker, settings, record = { kind, line -> recorded += kind to line },
        memory = memory, now = now, driverActive = driverActive, settlePause = settlePause)
    private var undoCalls = 0

    override fun run(step: Step, score: Score): StepOutcome = StepClock.step("crew") {
        StepClock.say("step", listOfNotNull(step.action, step.target).joinToString(" · ").take(160))
        engine.run(step, score).also { StepClock.say("outcome", outcome(it)) }
    }
    override fun actAt(barrier: StepOutcome.AtBarrier, score: Score): StepOutcome = engine.actAt(barrier, score)
    override fun look(image: Boolean): StepScreen? = runCatching { eyes.look(image) }.getOrNull()
    override fun finalAnswer(): String? = hands.finalAnswer()
    override fun answerIsOld(): Boolean = hands.answerIsOld()
    override fun movesDone(): Int = hands.movesDone()
    private var ranMs = 0L
    override fun running(ms: Long) { ranMs = ms }
    override fun revealUnresolved(): Boolean = engine.revealUnresolved()

    override fun check(expect: Expect, score: Score): Verdict =
        look(false)?.let { ExpectCheck.check(expect, it, null, score.facts, settings) } ?: Verdict.UNKNOWN

    @Volatile private var told: String? = null
    @Volatile private var inDoubt: String? = null
    override fun doubt(): String? = inDoubt
    @Volatile private var ranked: List<String> = emptyList()
    override fun standing(): List<String> = ranked
    override fun telling(answer: String?) { told = answer }

    override fun done(score: Score, screen: StepScreen?): Double? {
        val finished = score.plan?.milestones?.filter { it.state == MilestoneState.DONE }?.map { it.title }.orEmpty()
        // The proving call sees the page: a fresh look with the screenshot (never on a sensitive screen).
        val seen = runCatching { eyes.look(true) }.getOrNull()?.takeIf { !it.sensitive } ?: screen?.takeIf { !it.sensitive }
        val proven = told?.let { t -> runCatching { proof(t) }.getOrNull() }.orEmpty()
        ranked = proven.filter { com.cyclone.mobile.mind.SeenText.AMONG in it }
        val read = told?.let { t -> runCatching { readItself(t) }.getOrNull() } == true
        val request = FusedBoard.doneRequest(score.goal.text, finished, score.facts, seen, happened(), told, ranMs, proven,
            runCatching(changes).getOrDefault(emptyList()), read)
        val replies = runCatching { doneBoard.ask(request) }.getOrDefault(emptyList())
        // Which of the two questions held a finish back is the first thing to know when a good run ends in doubt.
        StepClock.event("finish") {
            org.json.JSONObject().put("name", "readings").also { out ->
                // Counts only: how much of the answer the phone had read itself, and whether that settled it.
                out.put("settled", FusedBoard.settled(replies, read))
                out.put("told", proven.size).put("read", proven.count { com.cyclone.mobile.mind.SeenText.NOWHERE !in it }).put("ranked", ranked.size)
                replies.forEachIndexed { i, reply ->
                    reply.noul("done")?.yes?.let { out.put("done$i", it) }
                    reply.noul("broken")?.yes?.let { out.put("broken$i", it) }
                    reply.noul("asks")?.yes?.let { out.put("asks$i", it) }
                }
            }
        }
        inDoubt = FusedBoard.doubt(replies)
        return FusedBoard.doneRead(replies, read)
    }

    override fun undo(moves: Int) = repeat(if (revealUnresolved()) 0 else moves.coerceIn(0, MAX_UNDO)) {
        runCatching { hands.execute(MindToolCall("undo-${++undoCalls}", "back", "{}"), JSONObject()) }
        recorded += "undo" to "Pressed Back to take back a move"
    }

    private fun outcome(o: StepOutcome): String = when (o) {
        is StepOutcome.Done -> "done, ${o.verdict.name.lowercase()}"
        is StepOutcome.NeedsMind -> "wakes the mind (${o.trigger}): ${o.reason}".take(240)
        is StepOutcome.Missed -> "missed: ${o.reason}".take(240)
        else -> o.javaClass.simpleName
    }

    override fun drain(): List<Pair<String, String>> = buildList { while (true) add(recorded.poll() ?: break) }

    override fun recover(): String? {
        if (revealUnresolved()) return null
        val done = Recovery({ look(false) }, { name, args -> hands.execute(MindToolCall("recover-${++undoCalls}", name, args.toString()), args) },
            mayGoBack = { !engine.backWouldClose() }).attempt()
        recorded += "recover" to (done?.let { "Got unstuck: $it" } ?: "Tried to get unstuck (close, Back, reopen): nothing changed")
        return done
    }

    override fun stats(): com.cyclone.mobile.mind.modes.RunRecord.Moves = engine.stats

    companion object { const val MAX_UNDO = 6 }
}
