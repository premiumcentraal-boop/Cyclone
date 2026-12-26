package com.cyclone.mobile.ui.overlay

import androidx.compose.runtime.*
import com.cyclone.mobile.voice.GlassAudio

internal val LocalAskAudio=staticCompositionLocalOf { GlassAudio.QUIET }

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
