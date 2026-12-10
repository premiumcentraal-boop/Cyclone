package com.cyclone.mobile.ui.overlay

import com.cyclone.mobile.runtime.background.WorkspaceTaskUi

/** Existing run incarnation key for reset-on-recreate/fold. No package or app trail is stored. */
internal data class IconRun(val task:String,val session:String,val display:Int,val workspace:String?,val generation:Long?,
                            val trace:String?,val start:Long){
 companion object {
  fun of(t:WorkspaceTaskUi):IconRun?{
   if(t.taskId.isBlank()||t.sessionId.isNullOrBlank()||t.displayId==null||t.displayId<0)return null
   if(t.startedAtMs<=0 && t.traceSessionId.isNullOrBlank() && t.sessionId=="default-foreground" &&
       (t.workspaceId.isNullOrBlank()||t.workspaceGeneration==null))return null
   return IconRun(t.taskId,t.sessionId,t.displayId,t.workspaceId,t.workspaceGeneration,t.traceSessionId,t.startedAtMs)
  }
 }
}
