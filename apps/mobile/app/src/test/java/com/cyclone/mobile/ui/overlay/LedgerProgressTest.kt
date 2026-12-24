package com.cyclone.mobile.ui.overlay
import com.cyclone.mobile.runtime.background.*
import com.cyclone.mobile.agent.contract.*
import org.junit.Test
import org.junit.Assert.*

class LedgerProgressTest {
    private val session="owned-demo"
    private val pkg="sample.calendar"
    private fun seed()=WorkspaceTaskUi("test",session,"Calendar",pkg,"Book a meeting with Sarah",phase=TaskPhase.WORKING,
        controlRevision=8,displayId=2,workspaceId="test-space",workspaceGeneration=2)
    private fun opened()=TaskHarnessState.begin(seed(),"phone.open_app")
    private fun finish(t:WorkspaceTaskUi=opened(),target:String=pkg,fresh:Boolean=true,revision:Long=8,accepted:Boolean=true):WorkspaceTaskUi {
      val source=SemanticObservationState("sample.home","before","b","",emptyList())
      val result=AgentSemanticVerifier.verify("phone.open_app",accepted,false,false,pkg,"",source,source.copy(packageName=target))
      return TaskHarnessState.finish(t,TaskOperationEvidence(session,2,revision,accepted,result.passed,fresh,result.basis,"test-space",2))
    }
    private fun stage(id:Int,l:String,s:OutcomeStageStatus)=OutcomeStage("s$id",id,pkg,"Calendar",null,l,status=s,currentAction=l.takeIf{s==OutcomeStageStatus.ACTIVE})
    private fun rows(t:WorkspaceTaskUi)=LedgerProgress.read(t,false).rows
    @Test fun noPlanIndexOrProjectedCompletedStageCreatesACheck() {
      val withPlan=seed().copy(plannedMilestones=listOf("Open Calendar","Check availability","Confirm the time"),plannedMilestoneIndex=1)
      assertEquals(listOf(LedgerRole.CURRENT,LedgerRole.NEXT),rows(withPlan).map{it.role})
      val staged=withPlan.copy(plannedStages=listOf(stage(0,"Open Calendar",OutcomeStageStatus.COMPLETED),stage(1,"Check availability",OutcomeStageStatus.ACTIVE)))
      assertFalse(rows(staged).any{it.role==LedgerRole.VERIFIED})
    }
    @Test fun activeBecomesCheckedOnlyAfterBoundFreshAcceptedPackage() {
      assertEquals("Opening Calendar",rows(opened()).single().label)
      val checked=rows(finish());assertEquals("App opened",checked.first().label);assertEquals(LedgerRole.VERIFIED,checked.first().role)
      for(t in listOf(finish(target="sample.wrong"),finish(fresh=false),finish(revision=7),finish(accepted=false)))
        assertFalse(rows(t).any{it.role==LedgerRole.VERIFIED})
    }
    @Test fun validatedAppIsNotTheMeetingOrTheAvailability() {
      val app=finish().copy(plannedStages=listOf(stage(0,"Check availability",OutcomeStageStatus.COMPLETED),stage(1,"Confirm the time",OutcomeStageStatus.ACTIVE)))
      assertEquals(listOf("App opened"),rows(app).filter{it.role==LedgerRole.VERIFIED}.map{it.label})
    }
    @Test fun unusableUnverifiedFailedStaleAndDuplicateRowsDoNotCheck() {
      val r=finish();val s=r.semanticSteps.single()
      for(x in listOf(r.copy(sessionId=null),r.copy(workspaceGeneration=null),r.copy(semanticSteps=listOf(s,s)),
        r.copy(semanticSteps=listOf(s.copy(state=SemanticStepState.FAILED))),r.copy(semanticSteps=listOf(s.copy(evidence=null))),
        r.copy(semanticSteps=listOf(s.copy(evidence="UNVERIFIED"))),r.copy(semanticSteps=listOf(s.copy(label="Meeting booked")))))
        assertFalse(rows(x).any{it.role==LedgerRole.VERIFIED})
    }
    @Test fun onlyARealQueueCanSupplyNextAndWorkingIsNotApproval() {
      val need=seed().copy(plannedStages=listOf(stage(0,"Checking Sarah’s availability",OutcomeStageStatus.ACTIVE),stage(1,"Confirm the time",OutcomeStageStatus.BLOCKED)))
      assertFalse(rows(need).any{it.role==LedgerRole.NEXT})
      for(terminal in listOf(OutcomeStageStatus.SKIPPED,OutcomeStageStatus.CANCELLED,OutcomeStageStatus.FAILED,OutcomeStageStatus.NEEDS_INPUT))
        assertFalse(rows(need.copy(plannedStages=listOf(need.plannedStages.first(),stage(1,"Confirm the time",terminal)))).any{it.role==LedgerRole.NEXT})
      assertEquals("Confirm the time",rows(need.copy(plannedStages=listOf(need.plannedStages.first(),stage(1,"Confirm the time",OutcomeStageStatus.QUEUED)))).last().label)
      assertFalse(rows(need.copy(plannedStages=need.plannedStages.reversed())).any{it.role==LedgerRole.NEXT})
    }
    @Test fun goalIsOwnedConstrainedAndNotAnUnrestrictedExcerpt() {
      assertEquals("Book a meeting with Sarah",LedgerProgress.read(seed(),false).goal)
      assertEquals("Review my schedule",LedgerProgress.read(seed().copy(goal="review my schedule"),false).goal)
      for(raw in listOf("Use password: example","Check account data","email me at test@example.invalid"))assertEquals("Your request",LedgerProgress.read(seed().copy(goal=raw),false).goal)
      assertEquals("Book a meeting",LedgerProgress.read(seed().copy(goal="Book a meeting with Sarah at 12342"),false).goal)
      assertEquals("Book a meeting",LedgerProgress.read(seed().copy(goal="Book a meeting with Sarah\nwith a private code"),false).goal)
      assertEquals("Set a reminder",LedgerProgress.read(seed().copy(goal="Please set a reminder for 10:17 tomorrow"),false).goal)
      assertEquals("Draft a message",LedgerProgress.read(seed().copy(goal="Draft an email to test@example.invalid"),false).goal)
      val hidden=seed().copy(loginAutofill=true)
      assertEquals("Your request",LedgerProgress.read(hidden,false).goal)
      assertFalse(rows(hidden).any{it.role==LedgerRole.VERIFIED||it.role==LedgerRole.NEXT})
    }
    @Test fun whenPausedItCannotContinueOrClaimAnUpcomingAction() {
      val t=finish().copy(phase=TaskPhase.PAUSED,plannedMilestones=listOf("Check the calendar","Confirm the time"),interruption=TaskInterruption("PAUSED","Your task is paused."))
      val r=LedgerProgress.read(t,true);assertEquals(listOf(LedgerRole.VERIFIED),r.rows.map{it.role})
    }
    @Test fun noTrustedPlanOrCurrentActionMeansNoMadeUpMilestones() {
        val x=LedgerProgress.read(seed().copy(plannedMilestones=emptyList()),false)
        assertEquals(listOf(LedgerRow(LedgerRole.CURRENT,"Working on it")),x.rows)
        val now=LedgerProgress.read(seed().copy(plannedMilestones=emptyList(),doing="Scrolling"),false)
        assertEquals(listOf(LedgerRow(LedgerRole.CURRENT,"Scrolling")),now.rows)
        assertEquals(emptyList<LedgerRow>(),LedgerProgress.read(seed().copy(phase=TaskPhase.DONE),false).rows)
        assertEquals("Your request",LedgerProgress.read(seed().copy(phase=TaskPhase.HUMAN),false).goal)
    }
}
