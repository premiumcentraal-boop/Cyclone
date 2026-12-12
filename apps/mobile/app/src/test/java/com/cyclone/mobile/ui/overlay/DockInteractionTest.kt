package com.cyclone.mobile.ui.overlay
import com.cyclone.mobile.runtime.background.*
import org.junit.Assert.*
import org.junit.Test

class DockInteractionTest {
    private val t=WorkspaceTaskUi("t","s","Calendar","example.synthetic","Check my calendar",phase=TaskPhase.WORKING,controlRevision=3,displayId=2,workspaceId="x",workspaceGeneration=4,startedAtMs=12)
    private val r=SideRoutes.from(t,null)!!
    private fun pull()=DockPull(8f,32f)
    @Test fun tapOrDeliberatePullOnReleaseOnce(){
        val a=pull();assertTrue(a.release(3f,4f));assertFalse(a.release(0f,0f))
        val b=pull();assertTrue(b.sample(2f,16f));assertTrue(b.sample(4f,29f));assertTrue(b.release(5f,32f));assertFalse(b.release(0f,46f))
    }
    @Test fun impatientDragIsNotTap(){val x=pull();x.sample(0f,10f);assertFalse(x.release(0f,17f))}
    @Test fun horizontalUpMultitouchAndCancelNeverFold(){
        for(x in listOf(pull().apply{sample(12f,4f)},pull().apply{sample(0f,-10f)},pull().apply{sample(0f,35f,false)},pull().apply{sample(0f,34f,true,true)},pull().apply{cancel()}))assertFalse(x.release(0f,45f))
    }
    private class Port(var route:SideRoute?,var a:DockAvailability=DockAvailability.READY):DockNotePort{
        var samples=0;var notes=0;var report:String?="Prefer after lunch."
        override fun availability(target:SideRoute)=if(target==route)a else DockAvailability.STALE
        override fun finishLocalSample(target:SideRoute):String?{samples++;return report}
        override fun addReviewedToExactRun(target:SideRoute,reviewed:String):Boolean{
            if(availability(target)!=DockAvailability.READY||notes>0||reviewed!=report)return false;notes++;return true
        }
    }
    @Test fun productionWithoutPortDoesNotStart(){assertTrue(DockNotes.begin(r,null)is DockVoice.Message)}
    @Test fun deniedUnavailableStaleNeverListen(){for(a in DockAvailability.entries- DockAvailability.READY){val p=Port(r,a);assertTrue(DockNotes.begin(r,p)is DockVoice.Message);assertEquals(0,p.samples);assertEquals(0,p.notes)}}
    @Test fun beginNeverSubmitsReviewNeverSubmits(){val p=Port(r);val start=DockNotes.begin(r,p);assertEquals(DockVoice.Listening,start);assertEquals(0,p.samples)
        assertSame(start,DockNotes.add(r,start,p));val review=DockNotes.review(r,start,p);assertEquals(DockVoice.Review("Prefer after lunch."),review);assertEquals(0,p.notes)
        assertTrue(DockNotes.add(r,review,p)is DockVoice.Message);assertEquals(1,p.notes);DockNotes.add(r,review,p);assertEquals(1,p.notes)}
    @Test fun runOrOwnershipChangeAtReviewDropsWithoutRead(){for(other in listOf(r.copy(task="b"),r.copy(session="other"),r.copy(generation=7),r.copy(revision=4),null)){
        val p=Port(r);val s=DockNotes.begin(r,p);p.route=other;assertTrue(DockNotes.review(r,s,p)is DockVoice.Message);assertEquals(0,p.samples);assertEquals(0,p.notes)}}
    @Test fun staleAtExplicitApplyDoesNotRetarget(){for(other in listOf(r.copy(task="b"),r.copy(session="b"),r.copy(workspace="other"),r.copy(started=34),r.copy(display=3),null)){
        val p=Port(r);val review=DockNotes.review(r,DockNotes.begin(r,p),p);p.route=other;assertTrue(DockNotes.add(r,review,p)is DockVoice.Message);assertEquals(0,p.notes)}}
    @Test fun emptyOrOversizedSampleDoesNotEnableAdd(){for(raw in listOf(null," ", "a".repeat(481))){val p=Port(r);p.report=raw;val result=DockNotes.review(r,DockVoice.Listening,p);assertTrue(result is DockVoice.Message);DockNotes.add(r,result,p);assertEquals(0,p.notes)}}
    @Test fun inactiveOrPausedNoPortCall(){val p=Port(r);assertSame(DockVoice.Quiet,DockNotes.add(r,DockVoice.Quiet,p))
        val paused=SideRoutes.from(t.copy(phase=TaskPhase.PAUSED,interruption=TaskInterruption("PAUSED","Paused",canResumeAfterHuman=true)),null)!!
        assertTrue(DockNotes.begin(paused,p)is DockVoice.Message);assertEquals(0,p.samples);assertEquals(0,p.notes)}
}
