package com.cyclone.mobile.ui.overlay

import android.content.Context

/**
 * How you call Cyclone from another app. Holding the power button (Android's assistant gesture) is the way in; nothing of
 * Cyclone's lies over your apps while it has nothing to do. Whoever wants the small floating button back turns it on.
 */
internal object AssistChoice {
    private const val FILE = "cyclone_ask_shortcut"
    private const val BUTTON = "floating_button"
    private const val VOICE = "assistant_starts_voice"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun showsButton(c: Context) = prefs(c).getBoolean(BUTTON, false)
    fun showButton(c: Context, show: Boolean) {
        prefs(c).edit().putBoolean(BUTTON, show).apply()
        OverlayChromeRuntime.refreshExternalSurface()
    }

    fun startsVoice(c: Context) = prefs(c).getBoolean(VOICE, false)
    fun startVoice(c: Context, voice: Boolean) = prefs(c).edit().putBoolean(VOICE, voice).apply()

    fun isAssistant(c: Context) = runCatching {
        c.getSystemService(android.app.role.RoleManager::class.java)?.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT) == true
    }.getOrDefault(false)

    /** What Settings says holding the button does now. */
    fun label(c: Context) = label(isAssistant(c), startsVoice(c))
    fun label(assistant: Boolean, voice: Boolean) = if (!assistant) "Not set up" else if (voice) "Start talking" else "Ask bar"

    /** The bar, unless you chose to start talking at once and Android itself sent the gesture. */
    fun opensBar(voice: Boolean, trusted: Boolean, microphone: Boolean) = !voice || !trusted || !microphone

    fun barIsOpen(snapshot: OverlayChromeSnapshot) =
        snapshot.state == OverlayChromeState.ANALYSIS && !snapshot.launcherCollapsed

    /** The button has no place on the screen now. Work, a question, a draft, voice and a pause always keep theirs. */
    fun suppress(hidden: Boolean, snapshot: OverlayChromeSnapshot, taskActive: Boolean, protectedCard: Boolean, backgroundCard: Boolean): Boolean =
        hidden && !taskActive && !protectedCard && !backgroundCard && !snapshot.voiceListening && !snapshot.userPaused &&
            snapshot.composerText.isBlank() && snapshot.gateClass == null &&
            (snapshot.state == OverlayChromeState.IDLE || (snapshot.launcherCollapsed && snapshot.state == OverlayChromeState.ANALYSIS))
}
