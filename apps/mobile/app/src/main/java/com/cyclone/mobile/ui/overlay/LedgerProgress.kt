package com.cyclone.mobile.ui.overlay

import com.cyclone.mobile.mind.mission.MindRedaction
import com.cyclone.mobile.runtime.background.*

/** Read-only, per-snapshot presentation for the ordinary, first-party progress card.
 * A plan cursor is not proof; a screen gesture is not a verified business outcome. */
internal enum class LedgerRole { VERIFIED, CURRENT, NEXT, PAUSED }
internal data class LedgerRow(val role:LedgerRole,val label:String)
internal data class LedgerRead(val goal:String,val rows:List<LedgerRow>)
internal object LedgerProgress {
    private val secret=Regex("""(?i)\b(password|passcode|secret|token|key|email|address|otp|pin|login|sign.?in|account|card number|iban|number|credential|wachtwoord)\b""")
    private val meeting=Regex("""(?i:(?:book|schedule|arrange|plan) (?:a |the )?(?:meeting|call|appointment)(?: with )?)(?:\p{Lu}[\p{Ll}’'\-]{1,19}(?: [\p{Lu}][\p{Ll}’'\-]{1,19})?)?""")
    private val routine=Regex("""(?i)(?:check|review|open|find|search|compare|update|organize|plan|prepare) (?:my |the |a |an )?(?:calendar|schedule|agenda|settings|battery settings|route|journey|flight|flights|document|documents|meeting|meetings|notes|reminders|weather|reminder|packing list|shopping list)""")
    private fun clean(raw:String?):String? {
        val x=raw?.trim()?.takeIf{it.length in 2..82 && '\n' !in it && '\r' !in it}?.trimEnd('.','?') ?:return null
        if(secret.containsMatchIn(x)||MindRedaction.scrubText(x)!=x||x.any{it.isDigit()||it=='@'||it=='/'||it=='='||it==':'||it=='<'||it=='>'||it.code<32}||!x.matches(Regex("""[\p{L}\p{M} ’'.,\-–—]+""")))return null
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
    fun read(t:WorkspaceTaskUi,paused:Boolean):LedgerRead {
        if(t.taskId.isBlank()||t.phase in setOf(TaskPhase.REVIEW,TaskPhase.HUMAN)||t.loginAutofill||t.confirmation!=null||t.interruption?.kind==TaskInterruptionKind.NEEDS_SECRET)
            return LedgerRead("Your request",listOf(LedgerRow(LedgerRole.PAUSED,"Needs your input")))
        if(t.phase in setOf(TaskPhase.DONE,TaskPhase.FAILED,TaskPhase.STOPPED))
            return LedgerRead("Your request",emptyList())
        val g=goal(t)
        val plan=t.plannedStages
        val currentStage=plan.singleOrNull{it.status==OutcomeStageStatus.ACTIVE}
        val safeStage=clean(currentStage?.currentAction)?:clean(currentStage?.objective)
        val plain=t.plannedMilestones;val i=t.plannedMilestoneIndex
        val priorOrder=plan.map{it.order}
        val ordered=plan.isNotEmpty()&&priorOrder.distinct().size==plan.size&&priorOrder.zipWithNext().all{(a,b)->b>a}
        val current=if(ordered) safeStage else if(plan.isEmpty()&&i in plain.indices)clean(plain[i])else null
        var next=if(ordered&&currentStage!=null) {
            // A BLOCKED dependency is not actionable or guaranteed: do not call it Next.
            plan.firstOrNull{it.order>currentStage.order&&it.status==OutcomeStageStatus.QUEUED}?.let{clean(it.objective)}
        }else if(plan.isEmpty()&&i in plain.indices)plain.getOrNull(i+1)?.let(::clean)else null
        val all=t.semanticSteps;val proper=all.all{it.id>0}&&all.zipWithNext().all{(a,b)->a.id<b.id} &&
            all.count{it.state==SemanticStepState.ACTIVE}<=1 && all.indexOfLast{it.state==SemanticStepState.ACTIVE}.let{it<0||it==all.lastIndex}
        val bound=t.taskId.isNotBlank()&&!t.sessionId.isNullOrBlank()&&(t.displayId?:-1)>=0&&
            ((t.workspaceId==null)==(t.workspaceGeneration==null))
        val trusted=if(proper&&bound)all else emptyList()
        // Only labels minted by TaskHarnessState.begin. Never render evidence strings or a projected DONE.
        val known=setOf("phone.open_app","phone.back","phone.home","phone.scroll","phone.type","compiled_skill","safe-other")
            .associateBy { TaskHarnessState.operationLabel(it,t.app) }
        fun past(s:SemanticTaskStep):String? {
            if(s.state!=SemanticStepState.DONE)return null
            return when {
                known[s.label]=="phone.open_app"&&s.evidence=="EXPECTED_PACKAGE"->"App opened"
                known[s.label]=="phone.type"&&s.evidence=="EDITABLE_TEXT_CHANGED"->"Field updated"
                known[s.label]=="phone.scroll"&&s.evidence=="SEMANTIC_PAGE_CHANGED"->"Page moved"
                known[s.label] in setOf("phone.home","phone.back")&&s.evidence=="PACKAGE_CHANGED"->"Navigation verified"
                s.label in known&&s.evidence in setOf("EXPLICIT_EXPECTATION","SELECTED_STATE_CHANGED","CHECKED_STATE_CHANGED","GOAL_LABEL_APPEARED","SEMANTIC_PAGE_CHANGED")->"App step verified"
                else->null
            }
        }
        // EXPECTED_PACKAGE proves which *requested operation* opened. The semantic row does not
        // carry its verified destination identity: never substitute the task's home app in a checkmark.
        val checked=trusted.asReversed().firstNotNullOfOrNull(::past)
        val op=trusted.lastOrNull{it.state==SemanticStepState.ACTIVE&&it.label in known}?.label
        val active= if(paused)clean(t.interruption?.prompt)?.takeUnless{it.lowercase() in setOf("your task is paused","work paused","paused","task paused")} else current?:op
        if(next?.equals(active,true)==true||next?.equals(checked,true)==true)next=null
        val rows=buildList {
            checked?.let{add(LedgerRow(LedgerRole.VERIFIED,it))}
            if(paused){if(active!=null)add(LedgerRow(LedgerRole.PAUSED,active))}
            else add(LedgerRow(LedgerRole.CURRENT,active?:if(t.phase==TaskPhase.STARTING)"Getting started" else if(checked==null)"No step details yet" else "Continuing your request"))
            if(!paused&&next!=null)add(LedgerRow(LedgerRole.NEXT,next))
        }
        return LedgerRead(g,rows)
    }
}
