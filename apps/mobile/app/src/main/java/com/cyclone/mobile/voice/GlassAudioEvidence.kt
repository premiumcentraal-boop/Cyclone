package com.cyclone.mobile.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Presentation receipts only: no transcript, sample, history, timer or permission. */
internal enum class GlassAudio(val caption:String, val active:Boolean=false) {
    QUIET("",false), OPENING("Opening microphone…"), READY("Listening…",true),
    INPUT("Hearing you…",true), FINISHING("Finishing dictation…"), OUTPUT("Speaking…",true)
}

internal class GlassAudioEvidence {
    private var epoch=0L
    private val current=MutableStateFlow(GlassAudio.QUIET)
    val state=current.asStateFlow()
    @Synchronized fun begin():Long {current.value=GlassAudio.OPENING;return ++epoch}
    @Synchronized fun ready(id:Long) {if(id==epoch && current.value==GlassAudio.OPENING)current.value=GlassAudio.READY}
    @Synchronized fun input(id:Long) {if(id==epoch && current.value in setOf(GlassAudio.OPENING,GlassAudio.READY))current.value=GlassAudio.INPUT}
    @Synchronized fun output(id:Long) {if(id==epoch && current.value==GlassAudio.OPENING)current.value=GlassAudio.OUTPUT}
    @Synchronized fun inputGap(id:Long) {if(id==epoch && current.value==GlassAudio.INPUT)current.value=GlassAudio.OPENING}
    @Synchronized fun outputIdle(id:Long) {if(id==epoch && current.value==GlassAudio.OUTPUT)current.value=GlassAudio.OPENING}
    @Synchronized fun finish(id:Long=epoch) {if(id==epoch && current.value!=GlassAudio.QUIET)current.value=GlassAudio.FINISHING}
    @Synchronized fun clear(id:Long=epoch) {if(id==epoch){++epoch;current.value=GlassAudio.QUIET}}
    @Synchronized fun current(id:Long)=id==epoch
}

/** A playback request or an earcon is not a spoken response. No output pane appears on owner/capture surfaces. */
internal fun workGlassEligible(t:VoiceTurn,protected:Boolean)=!protected && t.taskLive && !t.stopping &&
    t.offer==null && t.moment==null && t.phase !in setOf(VoicePhase.ASKING,VoicePhase.READBACK,VoicePhase.IDLE,VoicePhase.CLOSED,VoicePhase.DONE)
internal fun workGlassAudio(t:VoiceTurn,protected:Boolean,input:GlassAudio,output:GlassAudio):GlassAudio=when {
    !workGlassEligible(t,protected)->GlassAudio.QUIET
    t.speaking && output==GlassAudio.OUTPUT->GlassAudio.OUTPUT
    !t.speaking && t.phase==VoicePhase.LISTENING && input==GlassAudio.INPUT->GlassAudio.INPUT
    else->GlassAudio.QUIET
}

/** Only this premium session panel changes; the floating Driver button and protected faces keep their owner. */
internal fun pendingGlassFace(face:VoiceFace,t:VoiceTurn,eligible:Boolean,audio:GlassAudio):VoiceFace {
    if(!eligible)return face
    if(audio==GlassAudio.OUTPUT)return face.copy(status="Speaking",stateDescription="Speaking")
    if(audio.active)return face
    val label=when {
        t.speaking->"Preparing voice"
        t.phase==VoicePhase.LISTENING->"Voice input"
        else->return face
    }
    return face.copy(motion=OrbMotion.CALM,status=label,stateDescription=label,
        cyclone=if(face.cyclone==VoiceCopy.CAPTION_LISTENING)"" else face.cyclone)
}
