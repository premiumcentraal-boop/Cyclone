package com.cyclone.mobile.ui.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.cyclone.mobile.voice.GlassAudio

internal val LocalAskAudio=staticCompositionLocalOf { GlassAudio.QUIET }

/** Pigment caught inside a glass shoulder, above the source treatment and below the sharp ink.
 * One short breath per confirmed transition. No repaint clock in quiet, reduced or steady states. */
@Composable internal fun vocalGlass(audio:GlassAudio,still:Boolean):Modifier {
    if(!audio.active)return Modifier
    val pulse=if(!still)remember(audio){Animatable(1f)}else null
    if(pulse!=null)LaunchedEffect(pulse){pulse.animateTo(0f,tween(440,easing=FastOutSlowInEasing))}
    return Modifier.drawBehind {
        val p=pulse?.value?:0f
        val out=audio==GlassAudio.OUTPUT
        val gain=if(audio==GlassAudio.READY).83f else 1f
        val w=size.width;val h=size.height
        val a=if(out).30f else .77f
        drawRect(Brush.radialGradient(listOf(Color(0xff087cff).copy(alpha=(.63f+.08f*p)*gain),
            Color(0xff1259df).copy(alpha=.36f*gain),Color(0xff07234f).copy(alpha=.10f)),
            center=Offset(w*a,h*(.12f+.07f*p)),radius=maxOf(w*.76f,h*.93f)))
        drawRect(Brush.radialGradient(listOf(Color(0xff67ccff).copy(alpha=(.24f+.05f*p)*gain),Color.Transparent),
            center=Offset(w*(a+.06f),0f),radius=maxOf(h*.69f,w*.24f)))
    }
}

/** Same screen-off/keyguard policy as Ask. Only a mounted premium task voice pane registers;
 * the receiver is non-exported, has no new permission and is disposed with that pane. */
@Composable internal fun taskVoiceLocked(context:android.content.Context):Boolean {
    val key=remember(context){context.getSystemService(android.app.KeyguardManager::class.java)}
    val power=remember(context){context.getSystemService(android.os.PowerManager::class.java)}
    fun blocked(off:Boolean)=com.cyclone.mobile.ai.OverlayLockScreenPolicy.blocked(off,key?.isKeyguardLocked!=false,power?.isInteractive==true)
    var locked by remember(context){mutableStateOf(blocked(false))}
    DisposableEffect(context){
        val receiver=object:android.content.BroadcastReceiver(){
            override fun onReceive(c:android.content.Context?,i:android.content.Intent?) { locked=blocked(i?.action==android.content.Intent.ACTION_SCREEN_OFF) }
        }
        val filter=android.content.IntentFilter().apply{addAction(android.content.Intent.ACTION_SCREEN_OFF);addAction(android.content.Intent.ACTION_SCREEN_ON);addAction(android.content.Intent.ACTION_USER_PRESENT)}
        val registered=runCatching{androidx.core.content.ContextCompat.registerReceiver(context,receiver,filter,androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)}.isSuccess
        locked=!registered||blocked(false)
        onDispose{if(registered)runCatching{context.unregisterReceiver(receiver)}}
    }
    return locked
}
