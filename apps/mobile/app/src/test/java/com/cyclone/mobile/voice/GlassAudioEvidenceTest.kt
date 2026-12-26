package com.cyclone.mobile.voice

import org.junit.Assert.*
import org.junit.Test

class GlassAudioEvidenceTest {
    @Test fun startAloneIsNotAudio(){
        val e=GlassAudioEvidence();assertFalse(e.state.value.active)
        val a=e.begin();assertEquals(GlassAudio.OPENING,e.state.value);assertFalse(e.state.value.active)
        e.ready(a);assertEquals(GlassAudio.READY,e.state.value)
        e.input(a);e.ready(a);assertEquals(GlassAudio.INPUT,e.state.value)
        e.finish(a);e.input(a);assertFalse(e.state.value.active)
        e.clear(a);assertEquals(GlassAudio.QUIET,e.state.value)
    }
    @Test fun delayedReceiptsCannotTouchReplacement(){
        val e=GlassAudioEvidence();val first=e.begin();val second=e.begin()
        e.input(first);e.output(first);e.finish(first);e.clear(first)
        assertTrue(e.current(second));assertFalse(e.current(first));assertEquals(GlassAudio.OPENING,e.state.value)
        e.ready(second);e.clear();e.input(second);assertEquals(GlassAudio.QUIET,e.state.value)
    }
    @Test fun onlyConfirmedOutputCanMakeAWorkingResponseBlue(){
        val e=GlassAudioEvidence();val id=e.begin();val t=VoiceTurn(phase=VoicePhase.ACKING,taskLive=true,speaking=true)
        fun active()=workGlassAudio(t,false,GlassAudio.INPUT,e.state.value).active
        assertFalse(active());e.output(id);assertTrue(active());e.outputIdle(id);assertFalse(active())
        e.output(id);assertTrue(active());e.clear(id);assertFalse(active())
    }
    @Test fun alreadyActiveWorkingPanelRequiresInputAndExactState(){
        val t=VoiceTurn(phase=VoicePhase.LISTENING,taskLive=true)
        fun view(turn:VoiceTurn,protected:Boolean=false,input:GlassAudio=GlassAudio.INPUT)=workGlassAudio(turn,protected,input,GlassAudio.OUTPUT)
        assertEquals(GlassAudio.INPUT,view(t));assertFalse(view(t,input=GlassAudio.READY).active)
        assertFalse(view(t.copy(phase=VoicePhase.WORKING)).active)
        assertFalse(view(t.copy(taskLive=false)).active);assertFalse(view(t.copy(stopping=true)).active);assertFalse(view(t,true).active)
        for(p in listOf(VoicePhase.ASKING,VoicePhase.READBACK,VoicePhase.CLOSED,VoicePhase.DONE))assertFalse(view(t.copy(phase=p,speaking=true)).active)
    }
    @Test fun changingRecognizerHasNoCarryOverAndAwaitingSpeechDoesNotLie(){
        val e=GlassAudioEvidence();val id=e.begin();e.input(id);e.inputGap(id);assertFalse(e.state.value.active)
        e.input(id);assertEquals(GlassAudio.INPUT,e.state.value);e.clear(id);e.inputGap(id);assertFalse(e.state.value.active)
        val t=VoiceTurn(phase=VoicePhase.ACKING,taskLive=true,speaking=true);val f=VoiceFace.of(t)
        assertEquals("Preparing voice",pendingGlassFace(f,t,true,GlassAudio.QUIET).stateDescription)
        // Before the first sound a running task's panel looks as it always does while listening: bars, no still microphone.
        val hearing=VoiceTurn(phase=VoicePhase.LISTENING,taskLive=true);val bars=VoiceFace.of(hearing)
        assertEquals(OrbMotion.LISTEN,bars.motion);assertEquals(bars,pendingGlassFace(bars,hearing,true,GlassAudio.QUIET))
        assertEquals(f,pendingGlassFace(f,t,false,GlassAudio.QUIET));assertEquals("Speaking",pendingGlassFace(f,t,true,GlassAudio.OUTPUT).status)
    }
}
