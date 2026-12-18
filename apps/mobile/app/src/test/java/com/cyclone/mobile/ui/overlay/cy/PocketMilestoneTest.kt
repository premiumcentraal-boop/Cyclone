package com.cyclone.mobile.ui.overlay.cy
import com.cyclone.mobile.runtime.background.*
import org.junit.Assert.*
import org.junit.Test

class PocketMilestoneTest {
    private val t=WorkspaceTaskUi("r",sessionId="s",app="Calendar",packageName="com.example.calendar",goal="Review schedule",
        phase=TaskPhase.WORKING,controlRevision=2,displayId=1,workspaceId="w",workspaceGeneration=4,startedAtMs=55)
    private fun begun(x:WorkspaceTaskUi=t)=TaskHarnessState.begin(x,"phone.open_app")
    private fun evidence(x:WorkspaceTaskUi)=TaskOperationEvidence(x.sessionId!!,x.displayId!!,x.controlRevision,true,true,true,"VERIFIED",x.workspaceId,x.workspaceGeneration)
    private fun r(x:WorkspaceTaskUi?)=PocketRead.from(x)
    private fun w()=PocketWitness(PocketClaims())
    @Test fun onlyObservedActiveToRealVerifiedDoneAndNothingForPolls() {
        val a=begun();val d=TaskHarnessState.finish(a,evidence(a));val w=w()
        assertFalse(w.observe(r(a),true,1,1));assertFalse(w.observe(r(a),true,1,2))
        assertTrue(w.observe(r(d),true,1,180));assertFalse(w.observe(r(d),true,1,182))
        assertFalse(w().observe(r(d),true,1,183))
    }
    @Test fun approvalSecretInputPauseStoppedNullCannotBuildRead() {
        val a=begun()
        listOf(null,t,a.copy(phase=TaskPhase.HUMAN),a.copy(phase=TaskPhase.PAUSED),a.copy(phase=TaskPhase.REVIEW),
            a.copy(phase=TaskPhase.STOPPED),a.copy(sessionId=null),a.copy(displayId=null),a.copy(workspaceId=null),
            a.copy(loginAutofill=true),a.copy(interruption=TaskInterruption.needsSecret()),
            a.copy(confirmation=WorkspaceConfirmation("token","sample","node","fingerprint","send"))).forEach{assertNull(r(it))}
    }
    @Test fun causalEvidenceFailuresCannotNod() {
        val a=begun();val e=evidence(a)
        for(bad in listOf(e.copy(executionAccepted=false),e.copy(verified=false),e.copy(freshObservation=false),
            e.copy(controlRevision=9),e.copy(sessionId="other"),e.copy(displayId=2),e.copy(workspaceId="other"),
            e.copy(workspaceGeneration=3))){
            val w=w();assertFalse(w.observe(r(a),true,0,1))
            assertFalse(w.observe(r(TaskHarnessState.finish(a,bad)),true,0,50))
        }
    }
    @Test fun compactCannotBorrowAnUnrelatedWorkspaceOrTrace() {
        val x=begun().copy(traceSessionId="trace-owned")
        assertTrue(PocketRead.ownsCompact(x,x.taskId,x.sessionId!!));assertTrue(PocketRead.ownsCompact(x,x.taskId,"trace-owned"))
        assertFalse(PocketRead.ownsCompact(x,"different",x.sessionId));assertFalse(PocketRead.ownsCompact(x,x.taskId,""))
        assertFalse(PocketRead.ownsCompact(x,x.taskId,"other"));assertFalse(PocketRead.ownsCompact(null,"r","s"))
    }
    @Test fun newOwnerAndRecreatedSurfaceNeverReplay() {
        val a=begun();val d=TaskHarnessState.finish(a,evidence(a))
        for(other in listOf(d.copy(taskId="next"),d.copy(sessionId="new"),d.copy(displayId=2),
            d.copy(controlRevision=3),d.copy(workspaceId="next"),d.copy(workspaceGeneration=999),
            d.copy(startedAtMs=90),d.copy(traceSessionId="new-run"))){
            val w=w();w.observe(r(a),true,0,1);assertFalse(w.observe(r(other),true,0,50))
        }
        val rotated=w();assertFalse(rotated.observe(r(d),true,0,51))
    }
    @Test fun captureBeginsAndEndsBetweenDrawsStillDiscards() {
        val a=begun();val d=TaskHarnessState.finish(a,evidence(a));val w=w()
        w.observe(r(a),true,4,0);assertFalse(w.observe(r(d),true,6,16));assertFalse(w.observe(r(d),true,6,33))
    }
    @Test fun suppressionAndReshowAreSeedOnly() {
        val a=begun();val d=TaskHarnessState.finish(a,evidence(a));val w=w()
        w.observe(r(a),true,5,0);w.observe(r(d),false,5,20);assertFalse(w.observe(r(d),true,5,21))
        val b=begun(d);w.observe(r(b),true,5,24);assertTrue(w.observe(r(TaskHarnessState.finish(b,evidence(b))),true,5,26))
    }
    @Test fun lostPollAndOutOfOrderHistoryAreNotEvidence() {
        val a=begun();val d=TaskHarnessState.finish(a,evidence(a));val next=begun(d);val w=w()
        assertFalse(w.observe(r(d),true,0,1));assertFalse(w.observe(r(next),true,0,2))
        assertFalse(w.observe(r(a),true,0,3));assertFalse(w.observe(r(d),true,0,4))
    }
    @Test fun longStaleOrNegativeClockDoesNotPlay() {
        val a=begun();val d=TaskHarnessState.finish(a,evidence(a))
        for(now in listOf(20002L,0L)){val w=w();w.observe(r(a),true,0,1);assertFalse(w.observe(r(d),true,0,now))}
    }
    @Test fun twoHostsAndRapidStepsDoNotDoublePlayOrQueue() {
        val c=PocketClaims();val first=PocketWitness(c);val other=PocketWitness(c);val a=begun()
        val d=TaskHarnessState.finish(a,evidence(a));val b=begun(d);val e=TaskHarnessState.finish(b,evidence(b))
        first.observe(r(a),true,0,1);other.observe(r(a),true,0,1)
        assertTrue(first.observe(r(d),true,0,40));assertFalse(other.observe(r(d),true,0,41))
        first.observe(r(b),true,0,100);assertFalse(first.observe(r(e),true,0,130));assertFalse(first.observe(r(e),true,0,2000))
    }
    @Test fun aSuppressedRunningTicketNeverReappearsAfterSafetyReturns() {
        val lane=r(begun())!!.lane
        val t=PocketTicket(1000,4,lane);assertTrue(t.permits(1020,4,lane,true))
        assertFalse(t.permits(1030,4,lane,false));assertFalse(t.permits(1040,4,lane,true))
        val fastCapture=PocketTicket(1000,4,lane);assertFalse(fastCapture.permits(1030,6,lane,true))
        assertFalse(fastCapture.permits(1040,4,lane,true))
        val expired=PocketTicket(1000,4,lane);assertFalse(expired.permits(1440,4,lane,true))
        assertFalse(expired.permits(1200,4,lane,true))
    }
    @Test fun everySafetyFactRequired() {
        val a=PocketSafety(true,true,true,true,true,true,true,true,true,true,true,true);assertTrue(a.allowed)
        listOf(a.copy(visible=false),a.copy(nonEditable=false),a.copy(nonSecure=false),a.copy(clearCapture=false),
            a.copy(motion=false),a.copy(ordinary=false),a.copy(ownerFree=false),a.copy(inputFree=false),
            a.copy(sharingOff=false),a.copy(focused=false),a.copy(resumed=false),a.copy(enabled=false)).forEach{assertFalse(it.allowed)}
    }
    @Test fun artActuallyLeavesAtRestAndStaysInsideAvatar() {
        for(f in listOf(-1f,0f,1f,2f))assertNull(PocketPose.at(f))
        val all=(1..99).map{PocketPose.at(it/100f)!!}
        assertTrue(all.maxOf{it.dip}<.12f);assertTrue(all.maxOf{it.hand}<.24f);assertTrue(all.maxOf{it.smile}>.99f)
        assertTrue(all.all{it.spill in 0f..1f && it.travel in 0f..1f})
    }
}
