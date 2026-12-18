package com.cyclone.mobile.ui.overlay

import android.app.role.RoleManager
import android.content.Context

/** Owner choice, never changed on upgrade. The alternate must have actually opened from a trusted
 * assistant gesture; holding the role or an untrusted ACTION_ASSIST alone isn't evidence. */
internal object IdleLauncherChoice {
    private const val FILE="cyclone_ask_shortcut"
    private const val HIDDEN="idle_hidden"
    private const val VERIFIED="verified_assistant_destination"
    private const val TYPED="assistant_opens_typed_ask"
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    private fun role(c:Context)=runCatching { c.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT)==true }.getOrDefault(false)
    fun opensTyped(c:Context)=prefs(c).getBoolean(TYPED,false)
    fun setTyped(c:Context,typed:Boolean){
        if(opensTyped(c)==typed)return
        // Changing the destination invalidates proof of the old one; the bolt returns until the new choice opens.
        prefs(c).edit().putBoolean(TYPED,typed).remove(VERIFIED).putBoolean(HIDDEN,false).apply()
        OverlayChromeRuntime.refreshExternalSurface()
    }
    fun shouldOpenTyped(preferTyped:Boolean,trusted:Boolean,micGranted:Boolean)=preferTyped || !trusted || !micGranted
    private fun expected(c:Context)=if(shouldOpenTyped(opensTyped(c),true,
        c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==android.content.pm.PackageManager.PERMISSION_GRANTED))"typed" else "voice"
    fun alternateWorks(c:Context)=prefs(c).getString(VERIFIED,null)?.let{it==expected(c)&&role(c)} ?: false
    fun hidden(c:Context)=prefs(c).getBoolean(HIDDEN,false)&&alternateWorks(c)
    fun setHidden(c:Context,value:Boolean) {
        if(value && !alternateWorks(c))return
        prefs(c).edit().putBoolean(HIDDEN,value).apply()
        OverlayChromeRuntime.refreshExternalSurface()
    }
    /** Called only after the existing trusted role/caller/lock checks and real typed or voice opening. */
    fun verifiedAssistant(c:Context,typedShown:Boolean) {
        val opened=if(typedShown)"typed" else "voice"
        if(role(c) && expected(c)==opened)prefs(c).edit().putString(VERIFIED,opened).apply()
    }
    fun suppress(hidden:Boolean,snapshot:OverlayChromeSnapshot,taskActive:Boolean,protectedCard:Boolean,backgroundCard:Boolean):Boolean =
        hidden && !taskActive && !protectedCard && !backgroundCard && !snapshot.voiceListening && !snapshot.userPaused &&
        snapshot.composerText.isBlank() && snapshot.gateClass==null &&
        (snapshot.state==OverlayChromeState.IDLE || (snapshot.launcherCollapsed && snapshot.state==OverlayChromeState.ANALYSIS))
}
