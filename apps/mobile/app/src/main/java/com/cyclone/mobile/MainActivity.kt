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
import com.cyclone.mobile.ai.TaskResultNotifierV292
import com.cyclone.mobile.fastpath.InstalledAppInventory
import com.cyclone.mobile.gateway.GatewayDesktopPairingManager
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
        if (intent.action == Intent.ACTION_ASSIST) {
            rescueRedirect = true
            AssistActivity.forward(this, newIntent = false)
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
        if (intent.action == Intent.ACTION_ASSIST) {
            // It came from behind another app: that app goes back to the front, under Cyclone's bar.
            val wasBehind = !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
            AssistActivity.forward(this, newIntent = true)
            if (wasBehind) moveTaskToBack(true)
            return
        }
        setIntent(intent)
        if (!runtimeReady) {
            return
        }
        handlePairingIntent(intent)
        handleOverlayVoiceIntent(intent)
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
    private fun initializeCyclone() = com.cyclone.mobile.infrastructure.v31.CycloneProductStart.run(applicationContext)

    private fun handlePairingIntent(value: Intent?) {
        val uri = value?.data ?: return
        if (value.action != Intent.ACTION_VIEW || uri.scheme != "cyclone" || uri.host != "pair") return
        value.data = null // never copy the QR URI, nonce or session into another Activity or saved state
        val offer = GatewayDesktopPairingManager.offerQrPayload(uri.toString())
        startActivity(com.cyclone.mobile.gateway.GatewaySettingsActivity.reviewIntent(this, invalidQr = offer == null, fromQr = true, expectedQr = offer ?: 0L))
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

    companion object {
        const val ACTION_REQUEST_OVERLAY_VOICE = "com.cyclone.mobile.action.REQUEST_OVERLAY_VOICE"
        private const val REQUEST_OVERLAY_VOICE_PERMISSION = 385
    }
}
