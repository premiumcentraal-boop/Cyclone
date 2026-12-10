package com.cyclone.mobile.ui.overlay

import com.cyclone.mobile.owner.MomentKind
import com.cyclone.mobile.owner.OwnerMoment
import com.cyclone.mobile.runtime.background.*
import com.cyclone.mobile.task.*

/** Exact owner & visual route for a press. No content/coordinates retained or business approvals issued by this UI. */
internal data class SideRoute(val task:String,val session:String?,val display:Int?,val workspace:String?,val generation:Long?,
    val revision:Long,val started:Long,val engine:TaskEngine,val phase:TaskPhase,val tap:TaskCommand,val takeOver:Boolean) {
    val paused get()=tap!=TaskCommand.Pause
}
internal object SideRoutes {
    fun from(t:WorkspaceTaskUi,m:OwnerMoment?):SideRoute?{
        if(t.taskId.isBlank()||t.confirmation!=null||t.loginAutofill)return null
        val i=t.interruption;val engine=TaskEngines.of(t)
        if(i?.kind==TaskInterruptionKind.NEEDS_SECRET||i?.confirmationToken!=null||i?.canAutofill==true)return null
        // An actual inbox interaction, including a CONTROL request, retains its original owner card.
        // Only a derived, ordinary pause whose sole owner action is the existing Done may use this rail.
        if(m!=null&&(m.taskId!=t.taskId||m.kind!=MomentKind.HANDOVER||m.requestId!=null||
                    t.phase!=TaskPhase.PAUSED||m.actions.map{it.command}!=listOf(TaskCommand.Done)))return null
        val tap=when{
            t.working && i==null && m==null -> TaskCommand.Pause
            t.phase!=TaskPhase.PAUSED || (i!=null&&i.reason!="PAUSED") -> return null
            engine==TaskEngine.MIND && t.resumable -> TaskCommand.Unpause
            !t.sessionId.isNullOrBlank() && t.displayId!=null && t.resumable && i?.canResumeAfterHuman==true -> TaskCommand.Done
            else -> return null
        }
        return SideRoute(t.taskId,t.sessionId,t.displayId,t.workspaceId,t.workspaceGeneration,t.controlRevision,t.startedAtMs,engine,
           t.phase,tap,tap==TaskCommand.Done&&i?.canTakeOver==true&&m==null)
    }
    fun permits(shown:SideRoute,latest:SideRoute?,command:TaskCommand,explicitStop:Boolean=false):Boolean=
        latest==shown && when(command){
            TaskCommand.Stop -> explicitStop
            TaskCommand.TakeOver -> shown.takeOver
            else -> command==shown.tap
        }
}
internal enum class SideRelease{NONE,TAP,STOP}
internal class SidePress(private val start:Long){
    private var valid=true
    fun cancel(){valid=false}
    fun track(inBounds:Boolean,inSlop:Boolean,sameSinglePointer:Boolean,consumed:Boolean):Boolean{
        if(!inBounds||!inSlop||!sameSinglePointer||consumed)cancel()
        return valid
    }
    fun armed(now:Long)=valid && now-start>=HOLD_MS
    fun release(now:Long):SideRelease{
        if(!valid || now<start)return SideRelease.NONE
        val result=if(armed(now))SideRelease.STOP else SideRelease.TAP
        valid=false;return result
    }
    companion object{const val HOLD_MS=1350L}
}


/** Comparands, not history: scope is held only by its current control, no physical points or content. */
internal fun compactTaskScope(t:WorkspaceTaskUi?)=t?.let{listOf(it.taskId,it.sessionId,it.displayId,it.workspaceId,
    it.workspaceGeneration,it.controlRevision,it.startedAtMs,it.engine,it.phase)}
internal fun compactSnapshotSame(a:OverlayChromeSnapshot,b:OverlayChromeSnapshot)=
    a.sessionId==b.sessionId&&a.state==b.state&&a.userPaused==b.userPaused&&a.minimized==b.minimized&&
    a.launcherCollapsed==b.launcherCollapsed&&a.composerText.isBlank()==b.composerText.isBlank()&&a.voiceListening==b.voiceListening
