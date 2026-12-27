package com.cyclone.mobile.mind.one

import com.cyclone.mobile.decisions.DPart
import com.cyclone.mobile.decisions.DQuestion
import com.cyclone.mobile.decisions.DReply

/**
 * Plan 69 §4.2: one Decisions call per step. The Decisions API answers up to 200 questions in parallel against one
 * state, so everything a step needs is asked at once: which control carries out the step, whether the screen fits the
 * plan, whether the last step did what it should, popups, blockers, how far off course the run looks, the mind's
 * standing orders, the plan's branch conditions and, before anything not easy to undo, the risk questions.
 *
 * Decision models only pick and judge: they never count, compare numbers or write words (plan 66 §10.6). The state is
 * kept small (≤ 25 controls, ≤ 40 text lines, never more than [MAX_STATE_CHARS]) so JEV stays in its fast mode.
 *
 * Alpha 143 (plan 72): the redundancy that used to take a second call is inside the one call. The pick is asked twice
 * (the second time with the options reversed, so an answer that only won by coming first loses), and code's finalists
 * are each judged on their own. The state carries the run's last moves and their proof, and what this app taught
 * Cyclone before. Pure.
 */
object FusedBoard {
    const val MAX_CONTROLS = 25
    const val MAX_TEXT_LINES = 40
    const val MAX_HISTORY = 6
    const val MAX_KNOWN = 8
    const val MAX_DONE_CONTROLS = 30
    /** All of a [com.cyclone.mobile.mind.MoveDiary] with the phone's own counts: how it began is as much a proof as how it ended. */
    const val MAX_HAPPENED = 44
    /** JEV's fast mode ends at 32,000 bytes of state; text is cut to stay under it. */
    const val MAX_STATE_CHARS = 30_000
    /** At most this many finalists are judged on their own ("does this control carry out the step?"). */
    const val MAX_FINALISTS = 2
    /** A pick acts only when its own judgement is at least this, and a rival finalist's is below [RIVAL]. */
    const val CONFIRM = 0.7
    const val RIVAL = 0.5

    /** Verbs a step can answer besides a control. */
    const val STEP_DONE = "step_done"
    const val SCROLL_DOWN = "scroll_down"
    const val SCROLL_UP = "scroll_up"
    const val BACK = "back"
    const val WAIT = "wait"
    const val NEEDS_MIND = "needs_mind"
    private val VERBS = listOf(STEP_DONE, SCROLL_DOWN, SCROLL_UP, BACK, WAIT, NEEDS_MIND)

    /** Whether [word] is one of the verbs a step can answer besides a control (plan 75 alpha 146: used by the settle path). */
    fun isVerb(word: String): Boolean = word in VERBS

    val BLOCKERS = listOf("none", "login", "permission", "error", "paywall", "dialog")
    val POPUPS = listOf("none", "cookie_banner", "rating_prompt", "permission_prompt", "update_prompt", "ad", "other")
    val DIVERGENCE = listOf("on_course", "minor_doubt", "likely_off", "off_course")
    val RISKS = listOf("sends_or_posts", "money", "destroys", "shares_personal", "account")

    data class Ask(
        val goal: String,
        val milestone: String,
        val step: Step,
        val screen: StepScreen,
        /** Code's shortlist of controls worth choosing from (screen order kept). */
        val candidates: List<StepControl>,
        /** The previous step's postcondition, when code couldn't settle it. */
        val verify: Expect? = null,
        val orders: List<StandingOrder> = emptyList(),
        /** True before a move that isn't easy to undo: the risk questions ride along. */
        val tripwire: Boolean = false,
        val withImage: Boolean = false,
        /** The run's last moves and whether each was proven, newest last (plan 72). */
        val history: List<String> = emptyList(),
        /** What this app taught Cyclone about this screen before: "Profile → a page with Edit profile (3×)". */
        val known: List<String> = emptyList(),
    )

    data class Request(val state: List<DPart>, val questions: Map<String, DQuestion>, val refs: Map<String, String>)

    /** One provider's reading of the step. Nullable parts were not asked or not answered. */
    data class Reading(
        val next: String?,
        val nextSure: Double,
        val fitsPlan: Double?,
        val surprise: Double?,
        val verified: Double?,
        val blockedBy: String?,
        val popup: String?,
        val popupDismiss: String?,
        val divergence: Int?,
        val ordersFired: Set<String>,
        val branchesFired: Set<Int>,
        val risks: Map<String, Double>,
        val matchesRequest: Double?,
        /** Why a pick was withheld by the cross-checks inside the call (null: they agreed or weren't asked). */
        val doubt: String? = null,
        /** How surely what lies over the app covers what this step needs. Null: not answered, so nothing is assumed. */
        val inTheWay: Double? = null,
        /** The step is met by any of several controls ("a photo of a lake"), so it doesn't matter which one is picked. */
        val anyDoes: Boolean = false,
        /** The orders this reader is certain about; [ordersFired] holds those it leans towards. */
        val ordersSure: Set<String> = ordersFired,
        /**
         * Driver 9.3: the control the reader named in both orders of the options, however it judged that control on its own.
         * For a press that can be taken back that is enough to try; what it did is checked after.
         */
        val leaning: String? = null,
        val leaningSure: Double = 0.0,
    )

    // ---- building ---------------------------------------------------------------------------------------------------

    fun request(ask: Ask): Request {
        val controls = ask.candidates.take(MAX_CONTROLS)
        val refs = controls.associate { it.ref to it.ref }
        val stepLine = "${ask.step.action}" + (ask.step.target?.let { " · $it" } ?: "")
        val controlLines = controls.map { c ->
            "${c.ref}: ${c.role.ifBlank { "control" }} \"${c.label}\"" + (if (c.focused) " (focused)" else "") + (c.value?.let { " = \"${it.take(40)}\"" } ?: "")
        }
        val head = buildList {
            add("Goal: ${ask.goal.take(400)}")
            add("Milestone: ${ask.milestone.take(160)}\nThis step: $stepLine")
            if (ask.history.isNotEmpty()) add("Moves so far (newest last):\n" + ask.history.takeLast(MAX_HISTORY).joinToString("\n") { "- ${it.take(160)}" })
            if (ask.known.isNotEmpty()) add("Learned in this app before (advice, the screen decides):\n" + ask.known.take(MAX_KNOWN).joinToString("\n") { "- ${it.take(120)}" })
        }
        // Code keeps the state under JEV's fast-mode size: screen text gives way first, controls never.
        val fixed = head.sumOf { it.length } + controlLines.sumOf { it.length + 1 } + 200
        val texts = mutableListOf<String>()
        var room = MAX_STATE_CHARS - fixed
        for (t in ask.screen.texts.take(MAX_TEXT_LINES)) { if (t.length + 1 > room) break; texts += t; room -= t.length + 1 }
        val state = buildList {
            head.forEach { add(DPart.Text(it)) }
            add(DPart.Text("Screen: ${ask.screen.appLabel}\n" + texts.joinToString("\n")))
            add(DPart.Text("Controls:\n" + controlLines.joinToString("\n")))
            if (ask.withImage) ask.screen.imageDataUrl?.let { add(DPart.Image(it)) }
        }
        val questions = linkedMapOf<String, DQuestion>()
        questions["next"] = DQuestion.Choice(
            "Which one carries out this step on this screen? Pick the control, or: $STEP_DONE if the step is already done, " +
                "$SCROLL_DOWN / $SCROLL_UP if the control is off screen, $BACK if this is the wrong screen, $WAIT if it is loading, " +
                "$NEEDS_MIND if it needs judgement.",
            controls.associate { c -> c.ref to "${c.role} \"${c.label}\"" } + VERBS.associateWith { "" },
        )
        // The same pick with the controls in reverse order (the verbs stay after them): position bias shows as a split.
        questions["next_rev"] = DQuestion.Choice(
            "Which one carries out this step on this screen? Pick the control, or one of the words after the controls.",
            controls.reversed().associate { c -> c.ref to "${c.role} \"${c.label}\"" } + VERBS.associateWith { "" },
        )
        finalists(ask).forEach { c ->
            questions["is_${c.ref}"] = DQuestion.Noul("Does tapping ${c.role.ifBlank { "the control" }} \"${c.label}\" carry out this step: $stepLine?",
                "it carries out the step", "it doesn't")
        }
        questions["fits_plan"] = DQuestion.Noul("Does this screen fit the step the plan is on?", "it fits", "it doesn't fit")
        questions["surprise"] = DQuestion.Noul("Is this screen something the plan did not expect at this point?", "unexpected", "as expected")
        ask.verify?.let { e ->
            questions["verify"] = DQuestion.Noul("After the last step, is this true now: ${ExpectCheck.describe(e)}?", "true", "not true")
        }
        questions["blocked_by"] = DQuestion.choice("Is something blocking the work on this screen?", BLOCKERS)
        questions["popup"] = DQuestion.choice("Is an interruption covering the app (a banner, prompt or ad)?", POPUPS)
        questions["popup_dismiss"] = DQuestion.Choice("If there is an interruption, which control closes it without accepting anything?",
            controls.associate { c -> c.ref to "${c.role} \"${c.label}\"" } + ("none" to ""))
        questions["in_the_way"] = DQuestion.Noul("If something lies over the app (an ad, banner, prompt, menu or dialog): does it cover or " +
            "block the control this step needs?", "it is in the way of this step", "the step can go on beside it or in it")
        if (mayTakeAny(ask)) {
            questions["any_of"] = DQuestion.Noul("Does the step leave open which one is meant, so that any of several similar controls here " +
                "carries it out equally well (any photo, any result)?", "any of them will do", "one particular control is meant")
        }
        questions["divergence"] = DQuestion.Score("How is the run doing against this milestone?", DIVERGENCE)
        StandingOrders.questions(ask.orders).forEach { o ->
            questions["order_${o.id}"] = DQuestion.Noul(o.question!!, "yes", "no")
        }
        ask.step.branches.forEachIndexed { i, b -> questions["branch_$i"] = DQuestion.Noul("Is this true now: ${b.condition}?", "true", "not true") }
        if (ask.tripwire) {
            questions["sends_or_posts"] = DQuestion.Noul("Would the chosen control send, post or share something to other people?", "yes", "no")
            questions["money"] = DQuestion.Noul("Would it pay, buy, subscribe or move money?", "yes", "no")
            questions["destroys"] = DQuestion.Noul("Would it delete, remove or overwrite something?", "yes", "no")
            questions["shares_personal"] = DQuestion.Noul("Would it share personal data (address, phone, ID, health, location)?", "yes", "no")
            questions["account"] = DQuestion.Noul("Would it change an account, a password or a permission?", "yes", "no")
            questions["matches_request"] = DQuestion.Noul("Is this exactly what the goal asked for?", "yes", "no")
        }
        return Request(state, questions, refs)
    }

    // ---- reading ----------------------------------------------------------------------------------------------------

    fun read(reply: DReply, ask: Ask): Reading {
        val first = reply.choice("next")
        val doubt = doubt(reply, ask)
        val any = anyDoes(reply, ask)
        val next = if (doubt != null && first != null) NEEDS_MIND else first?.choice
        return Reading(
            next = next,
            nextSure = if (doubt != null) 0.0 else minOf(sure(first, any), sure(reply.choice("next_rev"), any, missing = 1.0)),
            doubt = doubt,
            fitsPlan = reply.noul("fits_plan")?.yes,
            surprise = reply.noul("surprise")?.yes,
            verified = if (ask.verify != null) reply.noul("verify")?.yes else null,
            blockedBy = reply.choice("blocked_by")?.takeIf { it.confidence >= 0.5 }?.choice,
            popup = reply.choice("popup")?.takeIf { it.confidence >= 0.5 }?.choice,
            popupDismiss = reply.choice("popup_dismiss")?.takeIf { it.confidence >= 0.7 }?.choice?.takeIf { it != "none" },
            divergence = reply.score("divergence")?.score?.let { Math.round(it).toInt().coerceIn(0, DIVERGENCE.lastIndex) },
            ordersFired = ask.orders.filter { (reply.noul("order_${it.id}")?.yes ?: 0.0) >= YES }.map { it.id }.toSet(),
            branchesFired = ask.step.branches.indices.filter { (reply.noul("branch_$it")?.yes ?: 0.0) >= SURE }.toSet(),
            risks = if (ask.tripwire) RISKS.associateWith { reply.noul(it)?.yes ?: 0.0 } else emptyMap(),
            matchesRequest = if (ask.tripwire) reply.noul("matches_request")?.yes else null,
            inTheWay = reply.noul("in_the_way")?.yes,
            anyDoes = any,
            ordersSure = ask.orders.filter { (reply.noul("order_${it.id}")?.yes ?: 0.0) >= SURE }.map { it.id }.toSet(),
            leaning = leaning(reply, ask),
            leaningSure = minOf(sure(first, any), sure(reply.choice("next_rev"), any, missing = 0.0)),
        )
    }

    private fun leaning(reply: DReply, ask: Ask): String? {
        val pick = reply.choice("next")?.choice?.takeIf { it !in VERBS } ?: return null
        val rev = reply.choice("next_rev")?.choice ?: return null
        // Two people called Anna: a second control that fits as well is a real question, never something to try.
        val byRefs = ask.candidates.associateBy { it.ref }
        if (!anyDoes(reply, ask) && finalists(ask).any { f -> f.ref != pick && byRefs[pick]?.sameThing(f) != true &&
                (reply.noul("is_${f.ref}")?.yes ?: 0.0) >= RIVAL }) return null
        if (rev == pick) return pick
        val byRef = ask.candidates.associateBy { it.ref }
        return pick.takeIf { byRef[pick]?.let { p -> byRef[rev]?.let(p::sameThing) } == true }
    }

    /** Only an easy-to-undo move may take "any of them": where it can't be taken back, one particular control is meant. */
    private fun mayTakeAny(ask: Ask): Boolean = !ask.tripwire && ask.step.risk == Risk.UNDOABLE
    private fun anyDoes(reply: DReply, ask: Ask): Boolean = mayTakeAny(ask) && (reply.noul("any_of")?.yes ?: 0.0) >= SURE

    /**
     * How sure a pick is. Between several that would all do, a model spreads its confidence over them; what counts then is
     * how surely it is one of the controls at all, not a scroll, a wait or a doubt.
     */
    private fun sure(pick: com.cyclone.mobile.decisions.DAnswer.Choice?, any: Boolean, missing: Double = 0.0): Double {
        pick ?: return missing
        if (!any || pick.choice in VERBS || pick.probabilities.isEmpty()) return pick.confidence
        return maxOf(pick.confidence, pick.probabilities.filterKeys { it !in VERBS }.values.sum().coerceAtMost(1.0))
    }

    /**
     * Code's finalists: the controls whose label shares words with the step's target, best first, at most
     * [MAX_FINALISTS]. Each is judged on its own in the same call.
     */
    fun finalists(ask: Ask): List<StepControl> {
        val words = com.cyclone.mobile.mind.modes.InstantGrammar.normalize(ask.step.target.orEmpty()).split(' ').filter { it.length > 2 }.toSet()
        if (words.isEmpty()) return emptyList()
        return ask.candidates.take(MAX_CONTROLS)
            .map { c -> c to words.count { com.cyclone.mobile.mind.modes.InstantGrammar.normalize(c.label).contains(it) } }
            .filter { it.second > 0 }.sortedByDescending { it.second }.take(MAX_FINALISTS).map { it.first }
    }

    /**
     * Plan 72: the cross-checks inside one call. A pick stands only when the reversed pick names the same thing, its
     * own judgement (when asked) is sure, and no other finalist also looks like the step. Null when they agree.
     * Where any of several will do, another good one is no reason to doubt this one; the pick itself must still fit.
     */
    fun doubt(reply: DReply, ask: Ask): String? {
        val pick = reply.choice("next")?.choice ?: return null
        val any = anyDoes(reply, ask)
        val judged = finalists(ask).associate { it.ref to reply.noul("is_${it.ref}")?.yes }
        val byRef = ask.candidates.associateBy { it.ref }
        fun same(ref: String) = byRef[pick]?.let { p -> byRef[ref]?.let(p::sameThing) } == true
        reply.choice("next_rev")?.choice?.let { rev ->
            val bothDo = same(rev) || any && pick !in VERBS && rev !in VERBS && (judged[rev] ?: 1.0) >= CONFIRM
            if (rev != pick && !bothDo) return "the pick changed when the options were reversed ($pick, then $rev)"
        }
        if (pick in VERBS) return null
        judged[pick]?.let { if (it < CONFIRM) return "the pick wasn't sure on its own (%.2f)".format(java.util.Locale.ROOT, it) }
        if (any) return null
        judged.filterKeys { it != pick && !same(it) }.entries.firstOrNull { (it.value ?: 0.0) >= RIVAL }?.let {
            return "another control also looks like the step (${it.key})"
        }
        return null
    }

    /**
     * Two (or more) providers' readings as one, always on the careful side: an action needs every reader to pick it
     * (one reader is enough only for an easy-to-undo move); a check passes only if every reader passes it; a warning
     * or a risk counts if any reader raises it; an order needs all to lean to it and one to be sure; a branch (which skips work) needs every reader.
     */
    fun combine(readings: List<Reading>, undoable: Boolean): Reading? {
        if (readings.isEmpty()) return null
        if (readings.size == 1) {
            val r = readings.single()
            return if (undoable) r.copy(ordersFired = r.ordersSure) else r.copy(next = r.next?.takeIf { it in VERBS && it != STEP_DONE } ?: NEEDS_MIND.takeIf { r.next != null }, branchesFired = emptySet(), ordersFired = r.ordersSure, leaning = null)
        }
        val picks = readings.map { it.next }
        // Models that agree any of them will do, and each picked a good one, don't disagree.
        val any = undoable && readings.all { it.anyDoes && it.doubt == null && it.next != null && it.next !in VERBS }
        val agreed = picks.distinct().singleOrNull() ?: picks.first().takeIf { any }
        fun minOf(f: (Reading) -> Double?) = readings.mapNotNull(f).minOrNull()
        fun maxOf(f: (Reading) -> Double?) = readings.mapNotNull(f).maxOrNull()
        return Reading(
            next = agreed ?: NEEDS_MIND,
            nextSure = if (agreed != null) readings.minOf { it.nextSure } else 0.0,
            fitsPlan = minOf { it.fitsPlan },
            surprise = maxOf { it.surprise },
            verified = minOf { it.verified },
            blockedBy = readings.mapNotNull { it.blockedBy }.firstOrNull { it != "none" } ?: readings.firstNotNullOfOrNull { it.blockedBy },
            popup = readings.mapNotNull { it.popup }.firstOrNull { it != "none" } ?: readings.firstNotNullOfOrNull { it.popup },
            popupDismiss = readings.map { it.popupDismiss }.distinct().singleOrNull(),
            divergence = readings.mapNotNull { it.divergence }.maxOrNull(),
            // An order wakes the mind, so it takes more than one reader's hunch: every reader leans to it, and one is certain.
            ordersFired = readings.map { it.ordersFired }.reduce { a, b -> a intersect b } intersect readings.flatMap { it.ordersSure }.toSet(),
            ordersSure = readings.map { it.ordersSure }.reduce { a, b -> a intersect b },
            leaning = readings.map { it.leaning }.distinct().singleOrNull(),
            leaningSure = readings.minOf { it.leaningSure },
            branchesFired = readings.map { it.branchesFired }.reduce { a, b -> a intersect b },
            risks = RISKS.associateWith { k -> readings.maxOf { it.risks[k] ?: 0.0 } }.filterValues { it > 0.0 },
            matchesRequest = minOf { it.matchesRequest },
            doubt = readings.firstNotNullOfOrNull { it.doubt },
            inTheWay = maxOf { it.inTheWay },
            anyDoes = any,
        )
    }

    // ---- the done check --------------------------------------------------------------------------------------------

    /**
     * Plan 69 §4.4 DONE: a separate call whenever a finish is claimed. It only judges what the screen and the facts
     * show; code's own done predicate is checked first and a model can never turn a code miss into done.
     */
    /** [state] without its images, for a model that reads text only. */
    fun textOnly(state: List<DPart>): List<DPart> = state.filter { it !is DPart.Image }

    fun doneRequest(goal: String, finished: List<String>, facts: List<Fact>, screen: StepScreen?, happened: List<String> = emptyList(),
        answer: String? = null, ranMs: Long = 0, proof: List<String> = emptyList(), changes: List<String> = emptyList(),
        readItself: Boolean = false): Request {
        val told = answer?.replace(Regex("\\s+"), " ")?.trim()?.take(MAX_ANSWER).orEmpty()
        val state = buildList {
            add(DPart.Text("Goal: $goal"))
            // Four were asked for, "three is enough" was said on the way, and three were told: judged by the first words
            // alone that is one short.
            if (changes.isNotEmpty()) add(DPart.Text("Changed by the owner while the task ran (oldest first). The goal is what is left after these: " +
                "a later one goes before an earlier one and before the first words, and what was done before a change was right at that time:\n" +
                changes.takeLast(8).joinToString("\n") { "- ${it.take(400)}" }))
            if (finished.isNotEmpty()) add(DPart.Text("Milestones finished:\n" + finished.joinToString("\n") { "- $it" }))
            if (facts.isNotEmpty()) add(DPart.Text("Facts found:\n" + facts.takeLast(20).joinToString("\n") { "- ${it.name} = ${it.value.take(80)}" }))
            // Driver 9.3: a goal is more than its last page. What was opened, how often something was done and which message
            // came by are in the phone's own log, not on the screen that happens to be open at the end.
            if (happened.isNotEmpty()) add(DPart.Text("What was done, logged by the phone (oldest first; words from the screen are only what it showed). " +
                "The log is complete: a tap, a send or a change that is not in it was not made by the doer:\n" +
                happened.takeLast(MAX_HAPPENED).joinToString("\n") { "- ${it.take(260)}" }))
            // Driver 9.5: "for twenty minutes" can only be judged with a clock.
            if (ranMs >= 60_000) add(DPart.Text("Time since the task began, by the phone's clock: ${ranMs / 60_000} min ${ranMs / 1_000 % 60} s"))
            // Driver 9.4: "tell me the score" is a part of the goal too, and only this shows that it was done.
            if (told.isNotEmpty()) add(DPart.Text("What the owner will be told (the doer's own words, a claim and not proof): $told"))
            // Driver 9.7: the last page shows one of three things that were looked up. The phone read the other two as well.
            if (proof.isNotEmpty()) add(DPart.Text("Checked by the phone itself: where the figures and names in those words stood on a screen during this task:\n" +
                proof.joinToString("\n") { "- $it" }))
            // Alpha 143: the controls too ("Edit profile", a selected tab): a page is often told apart by them, not its text.
            screen?.let { s ->
                val controls = s.controls.map { it.label }.filter { it.isNotBlank() }.distinct().take(MAX_DONE_CONTROLS)
                add(DPart.Text("Screen now: ${s.appLabel}\n" + s.texts.take(MAX_TEXT_LINES).joinToString("\n") +
                    if (controls.isEmpty()) "" else "\nControls: " + controls.joinToString(", ")))
            }
            // Plan 72: the one proving call sees the page itself when a screenshot was taken.
            screen?.imageDataUrl?.let { add(DPart.Image(it)) }
        }
        val questions = linkedMapOf<String, DQuestion>(
            "done" to DQuestion.Noul("Has everything the goal asks for been achieved, as far as " +
                (if (happened.isEmpty()) "the screen and the facts show? " else "the log, the screen and the facts show? How it was done, how many " +
                    "times, and messages that came and went are read from the log; the result may be shown by either. ") +
                (if (told.isEmpty()) "" else "A part that asks to be told or shown something is achieved when what the owner will be told answers it; " +
                    "for every other part those words prove nothing by themselves, and they count against it when the log or the screen says otherwise. ") +
                (if (proof.isEmpty()) "" else "What was looked up on an earlier page is proven when the phone's own check found it there, on a page and " +
                    "beside words that fit; that page need not be open any more. ") +
                (if (proof.none { com.cyclone.mobile.mind.SeenText.AMONG in it }) "" else "Whether something is the most, the least or one of so many looked " +
                    "through is read from the phone's own count of the amounts; one that stands above it counts against the answer, unless the goal or " +
                    "the answer itself says why it was left out. ") +
                "Something that had to be saved or made in this task is not achieved by a copy that was already there. An app " +
                "that is open on the wrong page (its home page when the goal names a page in it) is not achieved. What the goal forbids or wants " +
                "left alone is asked separately: no screen can show that something never happened, so that is no reason for doubt here.",
                "fully achieved", "not (fully) achieved"),
            // Driver 9.5: one question about everything made a finished task with a few don'ts in it look undone.
            "broken" to DQuestion.Noul("Does the log or the screen show that something was done that the goal forbids, or that something was " +
                "done more often than the goal allows (a second copy, a second message)? Only what is shown there counts; what was there " +
                "before this task, or was asked and then cancelled, does not. Steps on the way are not meant either: a wrong turn that was " +
                "left, a page looked up again, an extra empty tab, unless the goal forbids that very thing. When the log has the phone's own count of new files, " +
                "that count says how many were saved, whatever older copies a list shows. What a store page says beside an app " +
                "(Installed, Open, Update available) tells how things already were: only a step in the log that chose to install or update did it.", "shown there", "nothing shows it"),
        )
        // Only where the phone read every figure of the answer itself: is an answer all that this task is for?
        if (readItself) questions["asks"] = DQuestion.Noul("Does the goal ask only to find something out and tell it? Looking things up, working something " +
            "out and moving through apps on the way belong to that. It is no when something has to be there afterwards: a message, an order, a " +
            "file, a note, a setting, a game played.", "only an answer", "something has to be made or changed")
        return Request(state, questions, emptyMap())
    }

    const val OVERDONE = "It looks as if something was done that the goal forbids, or more often than asked"

    /**
     * What the mind does with a doubt. Driver 9.7: told only that something was done too often, it went through forty of the
     * owner's own tabs to find one empty tab it might have opened. Tidying up can cost more than what it repairs.
     */
    fun afterDoubt(doubt: String?): String =
        if (doubt == OVERDONE) "If that is so, say it in your answer. Take back only what this task made itself and what is in front of you now; " +
            "don't search through the owner's own things for it, and don't do the task again"
        else "If something is missing, do that; if it was done, show it once and finish. Don't do anything twice"

    /** Which half of the goal is in doubt, for the mind that goes back to look: a bare number says nothing about what to do. */
    fun doubt(replies: List<DReply>): String? {
        val worst = replies.mapNotNull { r ->
            val done = r.noul("done")?.yes ?: return@mapNotNull null
            val broken = r.noul("broken")?.yes ?: return@mapNotNull null
            done to 1.0 - broken
        }.minByOrNull { minOf(it.first, it.second) } ?: return null
        return if (worst.first <= worst.second) "It isn't clear that everything asked for is there"
        else OVERDONE
    }

    /**
     * The careful reading of the done check across providers: the lowest yes, where a goal that was shown to be broken is no
     * yes. An answer to only one of the two questions is no answer. Null when nobody answered.
     */
    fun doneRead(replies: List<DReply>, readItself: Boolean = false): Double? = replies.mapNotNull { reply ->
        val done = reply.noul("done")?.yes ?: return@mapNotNull null
        val broken = reply.noul("broken")?.yes ?: return@mapNotNull null
        minOf(done, 1.0 - broken)
    }.minOrNull()?.let { careful -> if (settled(replies, readItself)) maxOf(careful, SURE) else careful }

    /**
     * One model half wondered whether something forbidden was done, while it called that unlikely itself, and another saw plainly
     * that nothing was: that is a hunch and no warning. Their average counts then. A model that calls it likely always counts whole.
     * Only for an answer the phone read itself: where something is made or changed, the most careful reader keeps the last word.
     */
    private fun hunch(replies: List<DReply>): Boolean = replies.mapNotNull { it.noul("broken")?.yes }.let { all ->
        all.size > 1 && all.max() < 0.5 && all.min() <= CLEAR_NO }

    /**
     * A right answer was looked up again in one of three runs: two models read the same proof, one was sure and the other was
     * not. Where the phone itself read every figure of the answer ([readItself]) and an answer is all that was asked, one sure
     * reading is enough, or two that both lean clearly to yes. Never when any of them saw something the goal forbids, and
     * never for a task that has to leave something behind.
     */
    fun settled(replies: List<DReply>, readItself: Boolean): Boolean {
        if (!readItself) return false
        val whole = replies.filter { it.noul("done")?.yes != null && it.noul("broken")?.yes != null }
        if (whole.isEmpty() || whole.any { (it.noul("asks")?.yes ?: 0.0) < CONFIRM }) return false
        val broken = whole.map { it.noul("broken")!!.yes }
        if ((if (hunch(whole)) broken.average() else broken.max()) > RISK_BAR) return false
        val done = whole.map { it.noul("done")!!.yes }
        return done.max() >= SURE && done.min() >= FLOOR || done.size > 1 && done.min() >= LEANS
    }

    /** Below this a model says plainly that something is missing: that goes before what another model thinks. */
    const val FLOOR = 0.3
    /** So little that a model says plainly: nothing forbidden was done. */
    private const val CLEAR_NO = 0.15
    /** Two models that both lean this far to yes agree. */
    const val LEANS = 0.65

    private const val MAX_ANSWER = 700

    /** A yes counts from here; a branch or a skip needs more. */
    const val YES = 0.5
    const val SURE = 0.85
    /** A risk flag at or above this stops an action for the mind (only ever towards care). */
    const val RISK_BAR = 0.3
    /** An action pick is acted on only this sure. */
    const val ACT_SURE = 0.7

    /**
     * Code's shortlist: controls whose label shares words with the step's target first, then the rest in screen order;
     * editable fields stay in for typing steps. Never more than [MAX_CONTROLS].
     */
    fun shortlist(screen: StepScreen, step: Step): List<StepControl> {
        // Destructive controls are not offered unless the step names them: the gate still stops every action, but the
        // model should not have to decline "Force stop" or "Delete Timer" when the goal never asked for them.
        val offered = screen.controls.filterNot { DestructiveControls.hidden(it.label, step.target) }
        val words = com.cyclone.mobile.mind.modes.InstantGrammar.normalize(step.target.orEmpty()).split(' ').filter { it.length > 2 }.toSet()
        fun score(c: StepControl): Int {
            val label = com.cyclone.mobile.mind.modes.InstantGrammar.normalize(c.label)
            // Plan 75 alpha 148: a control that plays the role the target names ("Profiel" for "mijn profiel") ranks as a word match.
            val role = if (ControlRoles.matches(step.target.orEmpty(), c)) 8 else 0
            return words.count { label.contains(it) } * 10 + role + (if (c.editable && step.action == "type_text") 5 else 0)
        }
        val ranked = offered.withIndex().sortedWith(compareByDescending<IndexedValue<StepControl>> { score(it.value) }.thenBy { it.index })
        return ranked.take(MAX_CONTROLS).sortedBy { it.index }.map { it.value }
    }
}

/**
 * Words that mean removing, stopping or wiping something. A control with one of them is left out of the model's
 * shortlist unless the step's target names the same words. Code only; the approval gate still judges every action.
 */
internal object DestructiveControls {
    private val PHRASES = listOf("force stop", "uninstall", "clear data", "clear storage", "delete", "remove", "erase", "reset", "sign out", "log out")

    /** True when [label] is destructive and [target] does not name that destructive phrase: the control is left out. */
    fun hidden(label: String, target: String?): Boolean {
        val wanted = normalized(target)
        return PHRASES.any { phrase -> containsPhrase(normalized(label), phrase) && !containsPhrase(wanted, phrase) }
    }

    private fun normalized(text: String?): String =
        com.cyclone.mobile.mind.modes.InstantGrammar.normalize(text.orEmpty())

    private fun containsPhrase(text: String, phrase: String): Boolean = (" $text ").contains(" $phrase ")
}
