package com.cyclone.mobile.ui.overlay
import com.cyclone.mobile.runtime.background.*
import com.cyclone.mobile.task.*
import com.cyclone.mobile.owner.*
import org.junit.Assert.*
import org.junit.Test

class WaterlineControlTest{
 private val w=WorkspaceTaskUi("t","s","Calendar","com.example.calendar","Show week",phase=TaskPhase.WORKING,controlRevision=4,displayId=2,workspaceId="q",workspaceGeneration=3)
 private val p=w.copy(phase=TaskPhase.PAUSED,interruption=TaskInterruption("PAUSED","Paused",canResumeAfterHuman=true))
 @Test fun thresholdsAndSingleDispatch(){for(ms in listOf(0L,20L,1349L,1350L,1360L,2000L)){
    val s=SidePress(100);assertEquals(ms>=1350,s.armed(ms+100));assertEquals(if(ms>=1350)SideRelease.STOP else SideRelease.TAP,s.release(ms+100));assertEquals(SideRelease.NONE,s.release(ms+5000))
 }}
 @Test fun cancelAndSlopEvenAfterArming(){for(reason in 0..3)for(dt in listOf(10L,1400L)){val s=SidePress(0)
    assertFalse(s.track(reason!=0,reason!=1,reason!=2,reason==3));assertFalse(s.armed(dt));assertEquals(SideRelease.NONE,s.release(dt))
 };val s=SidePress(4);assertTrue(s.track(true,true,true,false));s.cancel();assertEquals(SideRelease.NONE,s.release(1500))}
 @Test fun ordinaryOwnerCommands(){assertEquals(TaskCommand.Pause,SideRoutes.from(w,null)?.tap)
    assertEquals(TaskCommand.Done,SideRoutes.from(p,null)?.tap);assertEquals(TaskCommand.Unpause,SideRoutes.from(p.copy(taskId="mission-t"),null)?.tap)
    assertNull(SideRoutes.from(p.copy(resumable=false),null));assertNull(SideRoutes.from(p.copy(displayId=null),null))
    assertNull(SideRoutes.from(p.copy(interruption=TaskInterruption("PAUSED","Paused")),null))
 }
 @Test fun nonordinaryScreensNeverBecomeWorkControls(){for(ph in listOf(TaskPhase.REVIEW,TaskPhase.HUMAN,TaskPhase.DONE,TaskPhase.STOPPED,TaskPhase.FAILED))assertNull(SideRoutes.from(w.copy(phase=ph),null))
    assertNull(SideRoutes.from(p.copy(interruption=TaskInterruption.needsSecret()),null));assertNull(SideRoutes.from(p.copy(loginAutofill=true),null))
    assertNull(SideRoutes.from(p.copy(interruption=p.interruption!!.copy(canAutofill=true)),null))
    assertNull(SideRoutes.from(p.copy(interruption=p.interruption!!.copy(confirmationToken="synthetic")),null))
    for(k in MomentKind.entries){val m=OwnerMoment(w.taskId,TaskEngine.MIND,k,"Sample",emptyList(),requestId="owner-request")
       assertNull(SideRoutes.from(w,m));assertNull(SideRoutes.from(p,m))}
 }
 @Test fun acceptsOnlyTheExactDerivedOrdinaryHandover(){val m=OwnerMoment(w.taskId,TaskEngine.BACKGROUND_WORKSPACE,MomentKind.HANDOVER,"Paused",listOf(MomentAction(TaskCommand.Done,"I’m done",true)))
    assertEquals(TaskCommand.Done,SideRoutes.from(p,m)?.tap);assertNull(SideRoutes.from(p,m.copy(requestId="real-handover")))
    assertNull(SideRoutes.from(p,m.copy(taskId="other")));assertNull(SideRoutes.from(p,m.copy(actions=listOf(MomentAction(TaskCommand.Approve,"Approve")))))
 }
 @Test fun staleRouteCannotTapOrStop(){val r=SideRoutes.from(w,null)!!
    for(t in listOf(w.copy(taskId="replacement"),w.copy(sessionId="new"),w.copy(displayId=3),w.copy(workspaceId="other"),w.copy(workspaceGeneration=8),w.copy(controlRevision=9),w.copy(startedAtMs=123),p)){
        val other=SideRoutes.from(t,null);assertFalse(SideRoutes.permits(r,other,TaskCommand.Pause));assertFalse(SideRoutes.permits(r,other,TaskCommand.Stop,true))
    }
    assertFalse(SideRoutes.permits(r,null,TaskCommand.Stop,true));assertFalse(SideRoutes.permits(r,r,TaskCommand.Stop));assertTrue(SideRoutes.permits(r,r,TaskCommand.Stop,true))
    for(c in listOf(TaskCommand.Approve,TaskCommand.Confirm("X"),TaskCommand.Done,TaskCommand.Unpause,TaskCommand.TakeOver,TaskCommand.Decline))assertFalse(SideRoutes.permits(r,r,c,true))
 }
 @Test fun compactInvalidatesOwnerPhaseAndWindow(){val s=OverlayChromeSnapshot(OverlayChromeState.WORKING,"old")
    assertTrue(compactSnapshotSame(s,s));for(n in listOf(s.copy(state=OverlayChromeState.GATE),s.copy(sessionId="new"),s.copy(userPaused=true),s.copy(voiceListening=true),s.copy(minimized=true),s.copy(launcherCollapsed=true),s.copy(composerText="x")))assertFalse(compactSnapshotSame(s,n))
    for(t in listOf(w.copy(taskId="x"),w.copy(sessionId="y"),w.copy(controlRevision=88),p))assertNotEquals(compactTaskScope(w),compactTaskScope(t))
 }
 @org.junit.Test fun studioKeepsOneRealStepWhenTwoGenericAppLinesRepeat(){org.junit.Assert.assertEquals("Browsing Calendar" to null,studioLines("Checking Calendar","Browsing Calendar",false,null))}
 @org.junit.Test fun studioKeepsARealDistinctStep(){org.junit.Assert.assertEquals("Checking battery settings" to "Checking battery usage",studioLines("Checking battery settings","Checking battery usage",false,null))}
 @org.junit.Test fun ordinaryPauseDoesNotRepeatPausedButRetainsMeaningfulReason(){org.junit.Assert.assertEquals("Browsing Calendar" to null,studioLines("Checking Calendar","Browsing Calendar",true,"Your task is paused."))
  org.junit.Assert.assertEquals("Browsing Calendar" to "Review this event.",studioLines("Checking Calendar","Browsing Calendar",true,"Review this event."))}
}
