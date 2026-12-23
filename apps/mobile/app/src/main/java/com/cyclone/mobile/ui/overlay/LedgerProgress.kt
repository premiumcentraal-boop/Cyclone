package com.cyclone.mobile.ui.overlay

import com.cyclone.mobile.mind.mission.MindRedaction
import com.cyclone.mobile.mind.one.WheelMove
import com.cyclone.mobile.task.TaskEngine
import com.cyclone.mobile.runtime.background.*
import com.cyclone.mobile.ui.overlay.cy.PocketLane
import com.cyclone.mobile.ui.overlay.cy.PocketRead

/** Read-only, per-snapshot presentation for the ordinary, first-party progress card.
 * A plan cursor is not proof; a screen gesture is not a verified business outcome. */
internal enum class LedgerRole { VERIFIED, CURRENT, NEXT, PAUSED }
internal data class LedgerRow(val role:LedgerRole,val label:String)
internal data class LedgerRead(
    val goal: String,
    val rows: List<LedgerRow>,
    /** An ID-only observation. Only a witnessed transition can animate; a snapshot never implies one. */
    val proof: PocketRead? = null,
)

/** One bounded vocabulary per visible app, never a global history. Labels are minted by TaskHarnessState. */
internal class LedgerVocabulary(val app: String) {
    val labels = listOf("phone.open_app", "phone.back", "phone.home", "phone.scroll", "phone.type",
        "compiled_skill", "safe-other").associateBy { TaskHarnessState.operationLabel(it, app) }
}

internal object LedgerProgress {
    private val caption = Regex("""[\p{L}\p{M} ’'.,\-–—]+""")
    private val appProofs = setOf("EXPLICIT_EXPECTATION", "SELECTED_STATE_CHANGED",
        "CHECKED_STATE_CHANGED", "GOAL_LABEL_APPEARED", "SEMANTIC_PAGE_CHANGED")
    private val pausedCopy = setOf("your task is paused", "work paused", "paused", "task paused")
    private val secret=Regex("""(?i)\b(password|passcode|secret|token|key|email|address|otp|pin|login|sign.?in|account|card number|iban|number|credential|wachtwoord)\b""")
    private val meeting=Regex("""(?i:(?:book|schedule|arrange|plan) (?:a |the )?(?:meeting|call|appointment)(?: with )?)(?:\p{Lu}[\p{Ll}’'\-]{1,19}(?: [\p{Lu}][\p{Ll}’'\-]{1,19})?)?""")
    private val routine=Regex("""(?i)(?:check|review|open|find|search|compare|update|organize|plan|prepare) (?:my |the |a |an )?(?:calendar|schedule|agenda|settings|battery settings|route|journey|flight|flights|document|documents|meeting|meetings|notes|reminders|weather|reminder|packing list|shopping list)""")
    private fun clean(raw:String?):String? {
        val x=raw?.trim()?.takeIf{it.length in 2..82 && '\n' !in it && '\r' !in it}?.trimEnd('.','?') ?:return null
        if(secret.containsMatchIn(x)||MindRedaction.scrubText(x)!=x||x.any{it.isDigit()||it=='@'||it=='/'||it=='='||it==':'||it=='<'||it=='>'||it.code<32}||!x.matches(caption))return null
        return x.takeIf{it.isNotBlank()}
    }
    // When the real request has a date, an address or other private arguments, project only its
    // explicitly requested intent. This table returns constants; never echo its unmatched suffix.
    private val categories=listOf(
        """(?:book|schedule|arrange|plan) (?:me )?(?:(?:a|the|my) )?meeting""" to "Book a meeting",
        """(?:book|schedule|arrange|plan) (?:(?:a|the|my) )?appointment""" to "Schedule an appointment",
        """(?:book|schedule|arrange|plan) (?:(?:a|the|my) )?call""" to "Schedule a call",
        """(?:check|review|look at) (?:(?:my|the) )?(?:calendar|schedule|agenda)""" to "Review the schedule",
        """(?:set|create|add|schedule) (?:(?:a|the|my) )?reminder""" to "Set a reminder",
        """(?:draft|write|compose) (?:(?:a|an|the|my) )?(?:message|reply|email)""" to "Draft a message",
        """(?:send|reply to) (?:(?:a|an|the|my|this) )?(?:message|reply|email)""" to "Send a message",
        """(?:find|search for|look up|compare) (?:(?:a|some|my|the) )?(?:flight|flights)""" to "Find flights",
        """(?:find|search for|look up|compare) (?:(?:a|some|my|the) )?(?:train|trains)""" to "Find trains",
        """(?:plan|find|map) (?:(?:a|the|my) )?(?:route|journey|trip)""" to "Plan a route",
        """(?:read|summarize|summarise|review) (?:(?:a|the|my|this) )?(?:document|report|article)""" to "Review a document",
        """(?:organize|organise|sort) (?:(?:my|the|these) )?(?:photos|pictures)""" to "Organize photos",
        """(?:prepare|make|create) (?:(?:a|the|my) )?shopping list""" to "Make a shopping list",
    ).map{(pattern,caption)->Regex("""^(?:please )?(?:${pattern})\b""",RegexOption.IGNORE_CASE) to caption}
    private fun goal(t:WorkspaceTaskUi):String {
        val x=clean(t.goal)
        if(x!=null && (meeting.matches(x)||routine.matches(x)))return x.replaceFirstChar{it.uppercase()}
        val lead=t.goal.trimStart().take(120)
        return categories.firstOrNull{(pattern,_)->pattern.containsMatchIn(lead)}?.second ?: "Your request"
    }
    // These are tool outcomes, never proof that the owner's whole request succeeded.
    private const val WHEEL = "WHEEL_MOVE"
    fun wheelSteps(moves: List<WheelMove>): List<SemanticTaskStep> = moves.takeLast(2).map { move ->
        val label = when (move.tool) {
            "open_app" -> clean(move.app)?.let { "Opening $it" } ?: "Opening an app"
            "open_link" -> "Opening a link"
            "type_text" -> "Typing"
            "press_enter" -> "Pressing Enter"
            "scroll", "swipe" -> "Scrolling"
            "screen_read", "screen_look", "screen_find" -> "Looking at the page"
            "tap", "tap_point", "tap_sequence", "long_press" -> "Selecting a control"
            "back" -> "Going back"
            "home" -> "Going home"
            "wait" -> "Waiting"
            else -> "Checking the result"
        }
        SemanticTaskStep(move.id, label, if (move.ok) SemanticStepState.DONE else SemanticStepState.FAILED, WHEEL)
    }

    fun read(t: WorkspaceTaskUi, paused: Boolean, vocabulary: LedgerVocabulary? = null): LedgerRead {
        if (t.taskId.isBlank() || t.phase == TaskPhase.REVIEW || t.phase == TaskPhase.HUMAN ||
            t.loginAutofill || t.confirmation != null || t.interruption?.kind == TaskInterruptionKind.NEEDS_SECRET
        ) return LedgerRead("Your request", listOf(LedgerRow(LedgerRole.PAUSED, "Needs your input")))
        if (t.phase == TaskPhase.DONE || t.phase == TaskPhase.FAILED || t.phase == TaskPhase.STOPPED)
            return LedgerRead("Your request", emptyList())

        val moves = t.semanticSteps
        if (t.engine == TaskEngine.MIND && moves.size in 1..2 && moves.all { it.evidence == WHEEL } &&
            (moves.size == 1 || moves.first().id < moves.last().id)) {
            return LedgerRead(goal(t), buildList {
                if (moves.size == 2 && moves.first().state == SemanticStepState.DONE)
                    add(LedgerRow(LedgerRole.VERIFIED, moves.first().label))
                add(LedgerRow(if (paused) LedgerRole.PAUSED else LedgerRole.CURRENT, moves.last().label))
            })
        }

        val plan = t.plannedStages
        val plain = t.plannedMilestones
        val i = t.plannedMilestoneIndex
        val stage = plan.singleOrNull { it.status == OutcomeStageStatus.ACTIVE }
        val ordered = stage != null && plan.indices.all { j ->
            val item = plan[j]
            item.order >= 0 && item.id.isNotBlank() && (j == 0 || item.order > plan[j - 1].order)
        } && plan.distinctBy { it.id }.size == plan.size
        val current = when {
            ordered -> clean(stage?.currentAction) ?: clean(stage?.objective)
            plan.isEmpty() && i in plain.indices -> clean(plain[i])
            else -> null
        }
        // Never jump over a blocked dependency or advertise a later item when its predecessor is not legible.
        val next = when {
            current == null -> null
            ordered && stage != null -> {
                val following = plan.getOrNull(plan.indexOf(stage) + 1)
                following?.takeIf { item ->
                    item.status == OutcomeStageStatus.QUEUED && item.dependsOn.all { dependency ->
                        dependency == stage.id || plan.any {
                            it.id == dependency && it.order < stage.order && it.status == OutcomeStageStatus.COMPLETED
                        }
                    }
                }?.let { clean(it.objective) }
            }
            plan.isEmpty() && i in plain.indices -> clean(plain.getOrNull(i + 1))
            else -> null
        }

        val all = t.semanticSteps
        val proper = all.indices.all { j ->
            val item = all[j]
            item.id > 0 && (j == 0 || item.id > all[j - 1].id) &&
                (item.state != SemanticStepState.ACTIVE || j == all.lastIndex)
        }
        val bound = !t.sessionId.isNullOrBlank() && (t.displayId ?: -1) >= 0 &&
            ((t.workspaceId == null) == (t.workspaceGeneration == null))
        val trusted = if (proper && bound) all else emptyList()
        val known = if (trusted.isEmpty()) emptyMap()
            else (vocabulary?.takeIf { it.app == t.app } ?: LedgerVocabulary(t.app)).labels

        fun past(s: SemanticTaskStep): String? {
            if (s.state != SemanticStepState.DONE) return null
            val verb = known[s.label] ?: return null
            return when {
                verb == "phone.open_app" && s.evidence == "EXPECTED_PACKAGE" -> "App opened"
                verb == "phone.type" && s.evidence == "EDITABLE_TEXT_CHANGED" -> "Field updated"
                verb == "phone.scroll" && s.evidence == "SEMANTIC_PAGE_CHANGED" -> "Page moved"
                (verb == "phone.home" || verb == "phone.back") && s.evidence == "PACKAGE_CHANGED" -> "Navigation verified"
                s.evidence in appProofs -> "App step verified"
                else -> null
            }
        }
        // EXPECTED_PACKAGE proves which requested operation opened, not whose meeting was booked.
        val checked = trusted.asReversed().firstNotNullOfOrNull { step -> past(step)?.let { step.id to it } }
        val op = trusted.lastOrNull()?.takeIf { it.state == SemanticStepState.ACTIVE && it.label in known }
        val active = if (paused) clean(t.interruption?.prompt)?.takeUnless { it.lowercase() in pausedCopy }
            else current ?: op?.label
        val rows = buildList {
            checked?.let { add(LedgerRow(LedgerRole.VERIFIED, it.second)) }
            if (paused) {
                if (active != null) add(LedgerRow(LedgerRole.PAUSED, active))
            } else {
                val label = active ?: when {
                    t.phase == TaskPhase.STARTING -> "Getting started"
                    checked == null -> "No step details yet"
                    else -> "Continuing your request"
                }
                add(LedgerRow(LedgerRole.CURRENT, label))
                if (next != null && !next.equals(label, true) && !next.equals(checked?.second, true))
                    add(LedgerRow(LedgerRole.NEXT, next))
            }
        }
        // Feed only the exact, accepted check shown above to the same transition guard as Cy.
        // No visible progress, unbound rows, pauses, intervening human decisions or speculative "done".
        val proof = if (!paused && t.phase == TaskPhase.WORKING && t.interruption == null &&
            trusted.isNotEmpty() && t.sessionId != null && t.displayId != null
        ) PocketRead(
            PocketLane(t.taskId, t.sessionId, t.displayId, t.controlRevision, t.workspaceId,
                t.workspaceGeneration, t.traceSessionId, t.startedAtMs),
            op?.id, setOfNotNull(checked?.first), trusted.last().id
        ) else null
        return LedgerRead(goal(t), rows, proof)
    }
}
