package com.cyclone.mobile

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.cyclone.mobile.runtime.safe.SafeStartupGate
import com.cyclone.mobile.ui.overlay.AssistChoice
import com.cyclone.mobile.ui.overlay.DriverOverlay
import com.cyclone.mobile.ui.overlay.OverlayChromeRuntime
import com.cyclone.mobile.ui.overlay.OverlayUserAction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The assistant gesture (hold the power button, or swipe from a bottom corner): Cyclone's bar comes up over the app you are
 * in. This window is empty and see-through and closes itself at once, so that app stays where it was.
 *
 * Android owns the gesture and the choice of assistant. Cyclone never listens to the power button. This window can open the
 * microphone, so the manifest lets only Android itself start it, or Cyclone ([forward]).
 */
class AssistActivity : ComponentActivity() {
    private var voicePending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null || !open(trusted(intent))) finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!open(trusted(intent))) finish()
    }

    /** True when this window has to stay a moment: Android opens a microphone only for something on the screen. */
    private fun open(trusted: Boolean): Boolean {
        if (SafeStartupGate.blocked) {
            startActivity(Intent(this, com.cyclone.mobile.runtime.safe.SafeActivity::class.java).putExtra("startup", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        if (getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) != true || locked()) return false
        if (!OverlayChromeRuntime.isAttached()) {
            Toast.makeText(this, "Turn on Cyclone's phone control to use it from any app.", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val microphone = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (AssistChoice.opensBar(AssistChoice.startsVoice(this), trusted, microphone)) {
            val now = OverlayChromeRuntime.snapshot()
            android.util.Log.i("CycloneAssist", "state=${now.state} minimized=${now.minimized} collapsed=${now.launcherCollapsed} trusted=$trusted")
            // Held twice: the bar is already there and stays as it is; a window Android took away is put back.
            if (AssistChoice.barIsOpen(now)) OverlayChromeRuntime.refreshExternalSurface()
            else OverlayChromeRuntime.dispatch(OverlayUserAction.ASK_CYCLONE)
            return false
        }
        voicePending = true
        if (hasWindowFocus()) window.decorView.post(::startVoice)
        return true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) startVoice()
    }

    private fun startVoice() {
        if (!voicePending || !hasWindowFocus() || isFinishing) return
        voicePending = false
        val service = CycloneAccessibilityService.instance
        if (service == null || locked()) { finish(); return }
        DriverOverlay.openFromSystemAssistant(service)
        lifecycleScope.launch {
            withTimeoutOrNull(MICROPHONE_MS) { com.cyclone.mobile.voice.VoiceService.foreground.first { it } }
            finish()
        }
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    private fun locked() = getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true

    companion object {
        private const val MICROPHONE_MS = 1_800L
        private const val ASKED_BY_SYSTEM = "asked_by_system"

        /** Android keeps other apps away from this window, so what the intent says is true: it came straight from Android, or
         *  through the app itself, which anybody can start and which says whether it was Android. */
        private fun trusted(intent: Intent) = intent.getBooleanExtra(ASKED_BY_SYSTEM, true)

        /** A phone that chose Cyclone before 5.4 still starts the app itself for this gesture. */
        fun forward(from: Activity, newIntent: Boolean) {
            from.startActivity(Intent(from, AssistActivity::class.java).setAction(Intent.ACTION_ASSIST)
                .putExtra(ASKED_BY_SYSTEM, askedBySystem(from, newIntent))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }

        private fun askedBySystem(activity: Activity, newIntent: Boolean): Boolean {
            if (Build.VERSION.SDK_INT < 35) return false
            return runCatching {
                val caller = if (newIntent) activity.currentCaller else activity.initialCaller
                val uid = caller?.uid ?: return@runCatching false
                val packages = activity.packageManager
                uid == Process.SYSTEM_UID || packages.checkSignatures(Process.SYSTEM_UID, uid) == PackageManager.SIGNATURE_MATCH ||
                    // Pixel dispatches through the preinstalled SystemUI package under its own UID.
                    (caller.getPackage() == "com.android.systemui" && packages.getApplicationInfo("com.android.systemui", 0).let {
                        it.uid == uid && it.flags and ApplicationInfo.FLAG_SYSTEM != 0
                    })
            }.getOrDefault(false)
        }
    }
}
