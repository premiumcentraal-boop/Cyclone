package com.cyclone.mobile.ui.overlay

import kotlin.math.abs

/** Local to the printed grip. It never observes or retains a display coordinate. */
internal class DockPull(private val slop:Float,private val travel:Float) {
    private var valid=true
    private var moved=false
    fun sample(dx:Float,dy:Float,single:Boolean=true,consumed:Boolean=false):Boolean {
        if(!single||consumed||dy < -slop||abs(dx)>maxOf(slop,dy*.58f))valid=false
        if(abs(dx)>slop||abs(dy)>slop)moved=true
        return valid
    }
    fun release(dx:Float,dy:Float):Boolean{
        val pass=sample(dx,dy) && (!moved || dy>=travel)
        valid=false
        return pass
    }
    fun cancel(){valid=false}
}

/** Small, separately injected foreground study port. No binding exists in the app, no recording,
 * fallback to another task, network, owner reply or TaskCommand. An adapter must atomically recheck identity. */
internal enum class DockAvailability {READY,DENIED,UNAVAILABLE,STALE}
internal interface DockNotePort {
    fun availability(target:SideRoute):DockAvailability
    fun finishLocalSample(target:SideRoute):String?
    fun addReviewedToExactRun(target:SideRoute,reviewed:String):Boolean
}
internal sealed interface DockVoice {
    data object Quiet:DockVoice
    data object Listening:DockVoice
    data class Review(val text:String):DockVoice
    data class Message(val text:String):DockVoice
}
internal object DockNotes {
    private val stale=DockVoice.Message("This run changed. Nothing added.")
    fun begin(target:SideRoute,port:DockNotePort?):DockVoice=when{
        target.paused->DockVoice.Message("Resume before adding a note.")
        port==null->DockVoice.Message("Voice notes aren’t available for this run.")
        else->when(port.availability(target)){
            DockAvailability.READY->DockVoice.Listening
            DockAvailability.DENIED->DockVoice.Message("Microphone access is off. Nothing recorded.")
            DockAvailability.UNAVAILABLE->DockVoice.Message("Voice notes aren’t available for this run.")
            DockAvailability.STALE->stale
        }
    }
    fun review(target:SideRoute,current:DockVoice,port:DockNotePort?):DockVoice {
        if(current!=DockVoice.Listening)return current
        if(port==null||target.paused||port.availability(target)!=DockAvailability.READY)return stale
        return port.finishLocalSample(target)?.trim()?.takeIf{it.isNotBlank()&&it.length<=480}?.let{DockVoice.Review(it)}
            ?:DockVoice.Message("No words heard. Nothing added.")
    }
    fun add(target:SideRoute,current:DockVoice,port:DockNotePort?):DockVoice {
        if(current !is DockVoice.Review)return current
        if(port==null||target.paused||port.availability(target)!=DockAvailability.READY)return stale
        return if(port.addReviewedToExactRun(target,current.text))DockVoice.Message("Note added to this sample run.")else stale
    }
}
