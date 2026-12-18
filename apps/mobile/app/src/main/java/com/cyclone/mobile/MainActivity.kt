package com.cyclone.mobile

import android.Manifest
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.os.Build
import android.os.Process
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.view.ViewTreeObserver
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.mobilerun.portal.diagnostics.CycloneProcessDiagnostics
import com.cyclone.mobile.ai.AgentTraceRuntime
import com.cyclone.mobile.ai.OpenRouterModelPresets
import com.cyclone.mobile.ai.TaskResultNotifierV292
import com.cyclone.mobile.applearner.AppLearnerRuntime
import com.cyclone.mobile.applearner.PageAwarenessRuntime
import com.cyclone.mobile.automation.AutomationRuntime
import com.cyclone.mobile.brain.AdaptiveBrainRuntime
import com.cyclone.mobile.brain.BrainChatRuntime
import com.cyclone.mobile.brain.CycloneBrainRuntime
import com.cyclone.mobile.fastpath.InstalledAppInventory
import com.cyclone.mobile.guided.RoutineTeachingRuntime
import com.cyclone.mobile.gateway.GatewayDesktopPairingManager
import com.cyclone.mobile.skills.SkillRuntime
import com.cyclone.mobile.infrastructure.v31.CycloneV31ProductIntegration
import com.cyclone.mobile.infrastructure.v31.CycloneV31Runtime
import com.cyclone.mobile.runtime.safe.SafeSchedule
import com.cyclone.mobile.runtime.safe.SafeStartupGate
import com.cyclone.mobile.ui.v32.ask.GlassQuality
import com.cyclone.mobile.ui.v32.ask.VisualQuality
import com.cyclone.mobile.ui.overlay.OverlayChromeRuntime
import com.cyclone.mobile.ui.overlay.OverlayUserAction
import com.cyclone.mobile.ui.v32.CycloneMobileV32App

class MainActivity : ComponentActivity() {
    private var rescueRedirect = false
    private var runtimeReady by mutableStateOf(false)
    private var startupFailed by mutableStateOf(false)
    private var startupInProgress = false
    private var watchFirstContentDraw = true
    private var refreshHealthOnReturn = false
    private var assistantVoicePending = false
    private var deferredAssistantCaller: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (SafeStartupGate.blocked) {
            rescueRedirect = true
            startActivity(Intent(this, com.cyclone.mobile.runtime.safe.SafeActivity::class.java).putExtra("startup", true))
            finish()
            return
        }
        val needsRescue = com.cyclone.mobile.runtime.workspaces.ProfileSetupRuntime.currentUserId() > 0 &&
            !createDeviceProtectedStorageContext().getSharedPreferences("cyclone_profile_origin", MODE_PRIVATE).contains("source")
        if (needsRescue && !intent.getBooleanExtra("skip_profile_rescue", false)) {
            rescueRedirect = true
            startActivity(Intent(this, com.cyclone.mobile.ui.ProfileRescueActivity::class.java))
            finish()
            return
        }
        setContent {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                if (runtimeReady) {
                    CycloneMobileV32App()
                    SideEffect { afterFirstContentDraw() }
                } else {
                    MaterialTheme {
                        Surface(Modifier.fillMaxSize()) {
                            Column(
                                Modifier.padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(if (startupFailed) "Cyclone couldn't open safely" else "Opening Cyclone")
                                if (startupFailed) Button(onClick = ::beginStartup) { Text("Retry") }
                                else CircularProgressIndicator()
                            }
                        }
                    }
                }
            }
        }
        beginStartup()
    }

    private fun beginStartup() {
        if (startupInProgress || runtimeReady || rescueRedirect) return
        startupInProgress = true
        startupFailed = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { initializeCyclone() }
                // Compose-backed visual quality changes stay on the main thread.
                VisualQuality.load(this@MainActivity)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                CycloneProcessDiagnostics.recordNonFatal(applicationContext, "launcher.runtime.initialize", failure)
                startupFailed = true
                return@launch
            } finally {
                startupInProgress = false
            }
            runtimeReady = true
            handlePairingIntent(intent)
            handleOverlayVoiceIntent(intent)
            val verifiedCaller = deferredAssistantCaller
            deferredAssistantCaller = null
            handleAssistantIntent(intent, fromNewIntent = false, verifiedCaller = verifiedCaller)
        }
    }

    /**
     * Optional warming starts after the usable Compose shell has drawn, not after setContent
     * merely queues its first composition. Post outside the draw callback to remove the listener.
     */
    private fun afterFirstContentDraw() {
        if (!watchFirstContentDraw) return
        watchFirstContentDraw = false
        val content = findViewById<android.view.View>(android.R.id.content)
        val listener = object : ViewTreeObserver.OnDrawListener {
            private var dispatched = false
            override fun onDraw() {
                if (dispatched) return
                dispatched = true
                content.post {
                    content.viewTreeObserver.takeIf { it.isAlive }?.removeOnDrawListener(this)
                    if (isFinishing || isDestroyed) return@post
                    if (VisualQuality.resolved.value != GlassQuality.LITE) {
                        com.cyclone.mobile.ui.v32.TealMatrixShaders.warmAsync()
                    }
                    val app = applicationContext
                    lifecycleScope.launch(Dispatchers.IO) {
                        runCatching { InstalledAppInventory.warm(app) }
                        runCatching { com.cyclone.mobile.mind.local.NeedleRuntime.prepare(app) }
                        runCatching { TaskResultNotifierV292.ensureChannel(app) }
                    }
                }
            }
        }
        content.viewTreeObserver.addOnDrawListener(listener)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!runtimeReady) {
            // Capture the exact incoming caller while Android exposes it. Never inherit
            // the initial Activity caller's microphone authority for a newer intent.
            deferredAssistantCaller = if (intent.action == Intent.ACTION_ASSIST) isTrustedAssistantCaller(true) else null
            return
        }
        handlePairingIntent(intent)
        handleOverlayVoiceIntent(intent)
        handleAssistantIntent(intent, fromNewIntent = true)
    }

    override fun onResume() {
        super.onResume()
        if (rescueRedirect) return
        if (!runtimeReady || !refreshHealthOnReturn) return
        refreshHealthOnReturn = false
        lifecycleScope.launch(Dispatchers.IO) {
            // Permissions can change while away. Refresh health without rescanning the launcher.
            runCatching {
                CycloneV31Runtime.servicesOrNull()?.let { CycloneV31ProductIntegration.finalizeStartupWhenReady(it) }
            }.onFailure { CycloneProcessDiagnostics.recordNonFatal(applicationContext, "launcher.runtime.health", it) }
        }
    }

    override fun onStop() {
        super.onStop()
        refreshHealthOnReturn = true
        if (rescueRedirect || !runtimeReady) return
        val app = applicationContext
        lifecycleScope.launch(Dispatchers.IO) { runCatching { SafeSchedule.background(app) } }
    }

    /** Required store/policy wiring; the shell remains gated until these are ready. */
    private fun initializeCyclone() {
        check(!SafeStartupGate.blocked) { "Safe recovery must finish before the regular runtime opens" }
        val app = applicationContext
        AutomationRuntime.initialize(app)
        AppLearnerRuntime.initialize(app)
        SkillRuntime.initialize(app)
        PageAwarenessRuntime.initialize(app)
        AgentTraceRuntime.initialize(app)
        CycloneBrainRuntime.initialize(app)
        AdaptiveBrainRuntime.initialize(app)
        BrainChatRuntime.initialize(app)
        RoutineTeachingRuntime.initialize(app)
        migrateModelDefault()
        migrateCanonicalLearning()

        val v31 = CycloneV31Runtime.initialize(app)
        CycloneV31ProductIntegration.install(app, v31)
        CycloneV31ProductIntegration.finalizeStartupWhenReady(v31)
    }

    private fun handlePairingIntent(value: Intent?) {
        val uri = value?.data ?: return
        if (value.action != Intent.ACTION_VIEW || uri.scheme != "cyclone" || uri.host != "pair") return
        value.data = null // never copy the QR URI, nonce or session into another Activity or saved state
        val offer = GatewayDesktopPairingManager.offerQrPayload(uri.toString())
        startActivity(com.cyclone.mobile.gateway.GatewaySettingsActivity.reviewIntent(this, invalidQr = offer == null, fromQr = true, expectedQr = offer ?: 0L))
    }

    /**
     * Android owns the assistant role and hardware gesture. Cyclone merely handles ACTION_ASSIST
     * when the user has selected it as the system assistant. No raw Power-key interception exists.
     */
    private fun handleAssistantIntent(value: Intent?, fromNewIntent: Boolean, verifiedCaller: Boolean? = null) {
        if (value?.action != Intent.ACTION_ASSIST) return
        value.action = Intent.ACTION_MAIN
        val roles = getSystemService(RoleManager::class.java)
        if (roles?.isRoleHeld(RoleManager.ROLE_ASSISTANT) != true) return
        if (getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true) return
        if (!OverlayChromeRuntime.isAttached()) {
            Toast.makeText(this, "Set up Cyclone phone control to use the assistant shortcut.", Toast.LENGTH_SHORT).show()
            return
        }
        val trustedSystem = verifiedCaller ?: isTrustedAssistantCaller(fromNewIntent)
        android.util.Log.d("CycloneAssistant", if (trustedSystem) "System gesture confirmed" else "Opening typed assistant only")
        val entry=com.cyclone.mobile.ui.overlay.IdleLauncherChoice
        if (entry.shouldOpenTyped(entry.opensTyped(this),trustedSystem,
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)) {
            assistantVoicePending=false
            OverlayChromeRuntime.dispatch(OverlayUserAction.ASK_CYCLONE)
            if(trustedSystem)OverlayChromeRuntime.whenTypedAskShown { entry.verifiedAssistant(this,typedShown=true) }
            return
        }
        assistantVoicePending = true
        if (hasWindowFocus()) window.decorView.post(::openAssistantVoiceWhenVisible)
    }

    // ACTION_ASSIST is exported for Android role discovery. A forged intent must not
    // gain microphone authority merely by launching this Activity.
    private fun isTrustedAssistantCaller(fromNewIntent: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 35) return false
        return runCatching {
            val caller = if (fromNewIntent) currentCaller else initialCaller
            val uid = caller?.uid ?: return@runCatching false
            uid == Process.SYSTEM_UID || packageManager.checkSignatures(Process.SYSTEM_UID, uid) == PackageManager.SIGNATURE_MATCH ||
                // Pixel dispatches through the preinstalled SystemUI package under its own UID.
                (caller.getPackage() == "com.android.systemui" &&
                    packageManager.getApplicationInfo("com.android.systemui", 0).let { info ->
                        info.uid == uid && info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
                    })
        }.getOrDefault(false)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) openAssistantVoiceWhenVisible()
    }

    private fun openAssistantVoiceWhenVisible() {
        if (!assistantVoicePending || !hasWindowFocus() || isFinishing) return
        assistantVoicePending = false
        if (getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true) return
        val service = CycloneAccessibilityService.instance ?: return
        android.util.Log.d("CycloneAssistant", "Starting voice while visible")
        com.cyclone.mobile.ui.overlay.DriverOverlay.openFromSystemAssistant(service)
        // Android only allows a new microphone foreground service to start while visible. Keep
        // this activity in front until the existing live-voice path actually holds that service.
        lifecycleScope.launch {
            val held = withTimeoutOrNull(1_800) {
                com.cyclone.mobile.voice.VoiceService.foreground.first { it }
            } == true
            if (held && hasWindowFocus() && !isFinishing) {
                if(com.cyclone.mobile.ui.overlay.DriverOverlay.panelOpen.value && getSystemService(KeyguardManager::class.java)?.isDeviceLocked==false)
                    com.cyclone.mobile.ui.overlay.IdleLauncherChoice.verifiedAssistant(this@MainActivity,typedShown=false)
                moveTaskToBack(true)
            }
        }
    }

    private fun handleOverlayVoiceIntent(value: Intent?) {
        if (value?.action != ACTION_REQUEST_OVERLAY_VOICE) return
        value.action = Intent.ACTION_MAIN
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            moveTaskToBack(true)
            OverlayChromeRuntime.beginVoiceInput()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_OVERLAY_VOICE_PERMISSION)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_OVERLAY_VOICE_PERMISSION) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            moveTaskToBack(true)
            OverlayChromeRuntime.beginVoiceInput()
        } else {
            Toast.makeText(this, "Voice requests stay off until microphone access is allowed.", Toast.LENGTH_LONG).show()
        }
    }

    private fun migrateModelDefault() {
        val prefs = getSharedPreferences("cyclone_ai", MODE_PRIVATE)
        if (prefs.getBoolean("model_default_migrated", false)) return
        val selected = prefs.getString("openrouter_model", null)
        if (selected.isNullOrBlank()) prefs.edit().putString("openrouter_model", OpenRouterModelPresets.DEFAULT.id).apply()
        prefs.edit().putBoolean("model_default_migrated", true).apply()
    }

    /** Keep one canonical post-mission consolidator and disable the old optional duplicate worker. */
    private fun migrateCanonicalLearning() {
        val prefs = getSharedPreferences("cyclone_ai", MODE_PRIVATE)
        if (prefs.getBoolean("v292_learning_migrated", false)) return
        prefs.edit()
            .putBoolean("cloud_brain_refinement", false)
            .putBoolean("v292_learning_migrated", true)
            .apply()
    }

    companion object {
        const val ACTION_REQUEST_OVERLAY_VOICE = "com.cyclone.mobile.action.REQUEST_OVERLAY_VOICE"
        private const val REQUEST_OVERLAY_VOICE_PERMISSION = 385
    }
}
