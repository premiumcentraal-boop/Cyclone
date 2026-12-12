package com.cyclone.mobile.ui.overlay.cy

import com.cyclone.mobile.runtime.background.SemanticStepState
import com.cyclone.mobile.runtime.background.TaskPhase
import com.cyclone.mobile.runtime.background.WorkspaceTaskUi

/** Identity and integer step IDs only. Never copy labels, input values, coordinates or screen data. */
internal data class PocketLane(val task:String,val session:String,val display:Int,val revision:Long,
    val workspace:String?,val generation:Long?,val run:String?,val started:Long)
internal data class PocketRead(val lane:PocketLane,val active:Long?,val done:Set<Long>,val newest:Long) {
    companion object {
        /** A workspace record can coexist with a different floating session. Never borrow its event. */
        fun ownsCompact(task:WorkspaceTaskUi?,shownTaskKey:String,chromeSession:String):Boolean =
            task!=null && shownTaskKey==task.taskId && chromeSession.isNotBlank() &&
            (chromeSession==task.taskId || chromeSession==task.sessionId || chromeSession==task.traceSessionId)
        fun from(t:WorkspaceTaskUi?):PocketRead? {
            if(t==null || t.taskId.isBlank() || t.sessionId.isNullOrBlank() || t.displayId==null ||
                (t.workspaceId==null)!=(t.workspaceGeneration==null) || t.phase!=TaskPhase.WORKING ||
                t.loginAutofill || t.interruption!=null || t.confirmation!=null || t.semanticSteps.isEmpty())return null
            val rows=t.semanticSteps
            if(rows.any{it.id<=0} || rows.zipWithNext().any{(a,b)->b.id<=a.id})return null
            val active=rows.filter{it.state==SemanticStepState.ACTIVE}
            if(active.size>1 || (active.isNotEmpty()&&active.last().id!=rows.last().id))return null
            return PocketRead(PocketLane(t.taskId,t.sessionId,t.displayId,t.controlRevision,t.workspaceId,
                t.workspaceGeneration,t.traceSessionId,t.startedAtMs),active.singleOrNull()?.id,
                rows.filter{it.state==SemanticStepState.DONE}.mapTo(mutableSetOf()){it.id},rows.last().id)
        }
    }
}

/** At most one painted claim across the Home/Ask/floating representations of a run.
 * Bounded in memory; no labels, diagnostics, timestamps of user activity or persistence. */
internal class PocketClaims {
    private data class Mark(val id:Long,val paintedAt:Long)
    private val seen=LinkedHashMap<PocketLane,Mark>()
    @Synchronized fun take(lane:PocketLane,id:Long,now:Long):Boolean {
        val mark=seen[lane]
        if(id<=(mark?.id?:0))return false
        val okay=mark==null||now-mark.paintedAt>=750
        seen[lane]=Mark(id,if(okay)now else mark!!.paintedAt)
        if(seen.size>8)seen.remove(seen.keys.first())
        return okay
    }
}
internal class PocketWitness(private val claims:PocketClaims) {
    private var lane:PocketLane?=null
    private var armed:Long?=null
    private var ceiling=0L
    private var epoch=-1L
    private var enabled=false
    private var lastAt:Long?=null
    private var armedAt:Long?=null
    fun observe(r:PocketRead?,allow:Boolean,cut:Long,now:Long):Boolean {
        // A transition into an eligible host always seeds from what is already visible. Never play a restored row.
        if(r==null || !allow || !enabled || lane!=r.lane || epoch!=cut) {
            val same=r!=null&&lane==r.lane
            lane=r?.lane;armed=if(allow)r?.active else null
            ceiling=if(same)maxOf(ceiling,r?.newest?:0)else r?.newest?:0
            epoch=cut;enabled=allow&&r!=null;lastAt=null;armedAt=if(armed!=null)now else null;return false
        }
        if(r.newest<ceiling) { armed=null;armedAt=null;return false }
        val finished=armed?.takeIf{it in r.done && armedAt?.let{seen->now-seen in 0..20_000L}==true}
        val next=r.active?.takeIf{it>=ceiling}
        if(next!=armed) armedAt=if(next!=null)now else null
        armed=next;ceiling=maxOf(ceiling,r.newest)
        if(finished==null || !claims.take(r.lane,finished,now))return false
        val last=lastAt
        // Discard a burst instead of queuing repeated accents after the work has moved on.
        if(last!=null&&(now<last || now-last<750))return false
        lastAt=now;return true
    }
}

/** One unknown fact closes the path. Explicit fields make the privacy contract testable without Android. */
internal data class PocketSafety(val visible:Boolean,val nonEditable:Boolean,val nonSecure:Boolean,
    val clearCapture:Boolean,val motion:Boolean,val ordinary:Boolean,val ownerFree:Boolean,
    val inputFree:Boolean,val sharingOff:Boolean,val focused:Boolean,val resumed:Boolean,val enabled:Boolean) {
    val allowed:Boolean get()=visible&&nonEditable&&nonSecure&&clearCapture&&motion&&ordinary&&ownerFree&&
        inputFree&&sharingOff&&focused&&resumed&&enabled
}

/** Main-thread one-shot. Seeing a single blocked draw permanently discards this ticket even if the
 * next composition is already legal again. No surviving action is queued for the new surface. */
internal class PocketTicket(val ms:Long,val cut:Long,val lane:PocketLane) {
    private var discarded=false
    fun discard(){discarded=true}
    fun permits(now:Long,currentCut:Long,currentLane:PocketLane?,legal:Boolean):Boolean {
        if(!legal || cut!=currentCut || lane!=currentLane || now-ms !in 0 until POCKET_MS.toLong())discard()
        return !discarded
    }
}
