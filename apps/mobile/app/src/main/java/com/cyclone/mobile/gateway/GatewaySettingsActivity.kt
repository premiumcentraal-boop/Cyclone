package com.cyclone.mobile.gateway

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.cyclone.mobile.ui.v32.CycloneLiquidToggle
import com.cyclone.mobile.ui.v32.CycloneTheme
import com.cyclone.mobile.ui.v32.ask.AskGlassWorldSurface
import com.cyclone.mobile.ui.v32.ask.VisualQuality
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.delay

/** Single native destination for Settings, Home, the PC notice, and an external QR review. */
class GatewaySettingsActivity : ComponentActivity() {
    companion object {
        private const val INVALID_QR = "gateway_native_invalid_qr"
        private const val FROM_QR = "gateway_native_qr_review"
        private const val QR_GENERATION = "gateway_native_local_offer_id"
        private const val FROM_PENDING = "gateway_native_pending_notice"
        internal fun reviewIntent(context: Context, invalidQr: Boolean = false, fromQr: Boolean = false, fromPending: Boolean = false, expectedQr: Long = 0L) =
            Intent(context, GatewaySettingsActivity::class.java).putExtra(INVALID_QR, invalidQr)
                .putExtra(FROM_QR, fromQr).putExtra(FROM_PENDING, fromPending).putExtra(QR_GENERATION, expectedQr)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    private var invalid by mutableStateOf(false)
    private var fromQr by mutableStateOf(false)
    private var qrGeneration by mutableLongStateOf(0L)
    private fun route(value: Intent) {
        fromQr = value.getBooleanExtra(FROM_QR, false)
        qrGeneration = value.getLongExtra(QR_GENERATION, 0L)
        invalid = value.getBooleanExtra(INVALID_QR, false) || (value.getBooleanExtra(FROM_PENDING, false) &&
            GatewayV33TrustManager.pendingForUser(this) == null)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisualQuality.load(this)
        route(intent)
        GatewayRuntime.startPairingBootstrap(this)
        setContent {
            CycloneTheme(glass = true) {
                AskGlassWorldSurface(aiStage = false, previewQuality = null) {
                    GatewayControlCenter(this@GatewaySettingsActivity, invalid, fromQr, qrGeneration, ::finish)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        route(intent)
    }
}

@Composable
private fun GatewayControlCenter(activity: ComponentActivity, invalidQr: Boolean, fromQr: Boolean, qrGeneration: Long, close: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var event by remember { mutableStateOf<GatewayViewPhase?>(null) }
    var eventUntil by remember { mutableLongStateOf(0L) }
    var previousExpiry by remember { mutableLongStateOf(0L) }
    var didDecide by remember { mutableStateOf(false) }
    var technical by rememberSaveable { mutableStateOf(false) }
    var options by rememberSaveable { mutableStateOf(false) }
    var links by rememberSaveable { mutableStateOf(false) }
    var revoke by remember { mutableStateOf<Pair<String, String>?>(null) }
    var revokeAll by remember { mutableStateOf(false) }
    var forgetRecords by remember { mutableStateOf(false) }
    var scanMessage by remember { mutableStateOf<String?>(null) }

    fun refresh() { now = System.currentTimeMillis(); tick++ }
    fun note(phase: GatewayViewPhase) { event = phase; eventUntil = System.currentTimeMillis() + 8_000L; didDecide = true; refresh() }
    // Existing runtime has no live status subscription. Read it only while visible, never in the background.
    LaunchedEffect(activity) {
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { refresh(); delay(1_000L) }
        }
    }
    val status = remember(tick) { GatewayRuntime.status(activity) }
    val trust = status.optJSONObject("trust")
    val session = status.optJSONObject("connectedSession")
    val error = status.optString("lastSafeError").takeIf { it.isNotBlank() && it != "null" }
    val facts = GatewayFacts51(status.optBoolean("gatewayEnabled"), status.optBoolean("pairingBootstrapListening"),
        status.optBoolean("phoneControlReady", status.optBoolean("accessibilityConnected")), status.optBoolean("phoneControlNeedsRepair"),
        session?.optBoolean("connected") == true, trust?.optInt("activeSessionCount") ?: 0,
        trust?.optString("trustState").orEmpty(), trust?.optInt("trustedPcCount") ?: 0, error != null)
    val pendingNative = remember(tick) { GatewayV33TrustManager.pendingForUser(activity) }
    val pendingQr = remember(tick) { GatewayDesktopPairingManager.qrReviewForUser() }
    // A validated legacy-QR entrance cannot silently switch to a different v3.3 trust request.
    val native = pendingNative.takeUnless { fromQr || invalidQr }
    val qr = pendingQr?.takeIf { native == null && !invalidQr && (!fromQr || it.first == qrGeneration) }
    val replacedQr = fromQr && pendingQr != null && pendingQr.first != qrGeneration
    // A cached intent may survive process restart; never substitute a new offer for it.

    val review = when {
        native != null -> GatewayReview51(native.pcLabel, GatewayTrustPrompt.formatCode(GatewayTrustProtocolV33.matchCode(native)), native.expiresAtMs)
        qr != null -> GatewayReview51("", null, qr.second, legacy = true)
        else -> null
    }
    LaunchedEffect(invalidQr) {
        if (invalidQr) note(GatewayViewPhase.UNAVAILABLE)
    }
    LaunchedEffect(native?.challengeId, qr?.first, review?.expiresAt) {
        if (review != null) {
            previousExpiry = review.expiresAt; didDecide = false; event = null; scanMessage = null
        } else if (!didDecide && previousExpiry > 0L && System.currentTimeMillis() >= previousExpiry) {
            note(GatewayViewPhase.EXPIRED)
        }
        if (review == null) previousExpiry = 0L
    }
    val page = GatewayPresentation51.state(facts, review, event?.takeIf { now < eventUntil } ?: if (invalidQr || replacedQr || (fromQr && qr == null)) GatewayViewPhase.UNAVAILABLE else null)
    fun exit() {
        if (review?.legacy == true && qr != null) GatewayDesktopPairingManager.decideQrForUser(qr.first, false)
        close()
    }
    BackHandler { exit() }
    fun decide(allow: Boolean) {
        // Only a visible, unlocked native screen may act, and it can act only on what was rendered.
        if (!activity.hasWindowFocus() || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            activity.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) return
        val accepted = when {
            native != null -> {
                val current = GatewayV33TrustManager.pendingForUser(activity)
                current?.challengeId == native.challengeId && current.expiresAtMs > System.currentTimeMillis() &&
                    GatewayV33TrustManager.decideTrust(activity, native.challengeId, allow)
            }
            qr != null -> GatewayDesktopPairingManager.decideQrForUser(qr.first, allow)
            else -> false
        }
        note(if (!accepted) GatewayViewPhase.EXPIRED else if (allow) GatewayViewPhase.ALLOWED else GatewayViewPhase.REJECTED)
    }
    fun changeGateway(on: Boolean) {
        runCatching { if (on) GatewayRuntime.enable(activity) else GatewayRuntime.disable(activity) }
            .onFailure { scanMessage = "Could not change the gateway. Check connection details." }
        event = null; refresh()
    }
    val action: Pair<String, () -> Unit>? = when (page.phase) {
        GatewayViewPhase.OFF -> "Turn on PC link" to { changeGateway(true) }
        // Ending only the session would not last: a paired PC comes back within seconds. Off is off, by cable and Wi-Fi.
        GatewayViewPhase.CONNECTED -> "Disconnect" to { changeGateway(false) }
        GatewayViewPhase.REPAIR -> "Open Accessibility" to { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        GatewayViewPhase.BRIDGE -> "Check again" to { GatewayRuntime.startPairingBootstrap(activity); refresh() }
        else -> null
    }
    Gateway51Screen(page, review, now, ::exit, ::decide, action?.second, action?.first) {
        if (review == null && (facts.paired > 0 || facts.transport)) {
            GatewayFold51("Paired PCs", "${facts.paired} paired", links, { links = !links }) {
                val paired = remember(tick) { runCatching { GatewayV33TrustManager.linkedPcs(activity) }.getOrDefault(emptyList()) }
                paired.forEach { pc ->
                    val active = remember(tick, pc.trustId) { GatewayV33TrustManager.isSessionActive(activity, pc.trustId) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(pc.pcLabel.ifBlank { "PC" }, color = Color.White)
                            Text(if (active) "Session active" else linkedPcLastUsed(pc), style = MaterialTheme.typography.bodySmall)
                        }
                        val reviewSync = remember(tick, pc.trustId) { TelepathicUsbBind.canReview(activity, pc.trustId) }
                        if (reviewSync) TextButton(onClick = { TelepathicUsbBind.review(activity, pc.trustId); refresh() }) {
                            Text("Review summary sync")
                        }
                        val prepared = remember(tick,pc.trustId) { TelepathicWan.keyPrepared(activity,pc.trustId,pc.generation) }
                        if(prepared) {
                            TextButton(onClick={ TelepathicWan.configure(activity,pc.trustId,pc.generation) }) { Text("Summary relay") }
                            TextButton(onClick={ TelepathicWan.disable(activity,pc.trustId,pc.generation) }) { Text("Disable summaries") }
                        }
                        TextButton(onClick = { revoke = pc.trustId to pc.pcLabel }) { Text("Remove") }
                    }
                }
                if (paired.isNotEmpty()) TextButton(onClick = { revokeAll = true }) { Text("Remove all paired PCs") }
                val share by com.cyclone.mobile.capture.LiveCaptureSessionManager.state.collectAsState()
                val sharing = share.scope == com.cyclone.mobile.capture.CaptureScope.WHOLE_DISPLAY && share.phase in
                    setOf(com.cyclone.mobile.capture.ScreenSharePhase.STARTING, com.cyclone.mobile.capture.ScreenSharePhase.LIVE)
                TextButton(onClick = {
                    if (sharing) com.cyclone.mobile.capture.LiveCaptureService.stop(activity)
                    else com.cyclone.mobile.capture.LiveScreenShare.start(activity, revealOverlay = false)
                    refresh()
                }) { Text(if (sharing) "Stop screen sharing" else "Share screen with PC (Wi-Fi)") }
            }
        }
        // Always open: a switch the PC waits for must not be hidden behind a closed section.
        if (review == null) GatewayCard51("Without the cable") {
            val wifiLink = remember(tick) { com.cyclone.mobile.link.PhoneLinkRuntime.wifiWanted(activity) }
            GatewayToggle51("Stay linked over Wi-Fi", wifiLink) { com.cyclone.mobile.link.PhoneLinkRuntime.setWifi(activity, it); refresh() }
            Text("Your paired PC can reach Cyclone without the cable, on the same Wi-Fi, also with the screen off. Away from that Wi-Fi the link waits and comes back by itself. A locked phone stays locked.",
                style = MaterialTheme.typography.bodySmall)
            val limited = remember(tick) { activity.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(activity.packageName) == false }
            if (wifiLink && limited) TextButton(onClick = {
                runCatching { activity.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:${activity.packageName}"))) }
            }) { Text("Let Cyclone run with the screen off") }
            val records = remember(tick) { com.cyclone.mobile.record.RunRecords.wanted(activity) }
            GatewayToggle51("Keep full run records", records) { com.cyclone.mobile.record.RunRecords.setWanted(activity, it); refresh() }
            Text("Every step with its picture, screen, timing and cost, for your paired PC. Passwords, codes and banking apps stay out. " +
                "The words Cyclone types are left out too, but a picture shows what was on the screen.", style = MaterialTheme.typography.bodySmall)
            val keptRecords = remember(tick) { com.cyclone.mobile.record.RunRecords.kept(activity) }
            if (keptRecords > 0) TextButton(onClick = { forgetRecords = true }) { Text("Delete run records from this phone") }
        }
        // Below the link itself: this road only carries how a run went, and looked like the way to use the PC from far away.
        if(review == null) TextButton(onClick = {
            activity.startActivity(Intent(activity,TelepathicDistanceActivity::class.java))
        }) { Text("Send run summaries over the internet") }
        GatewayFold51("Connection settings", "", options, { options = !options }) {
            GatewayToggle51("PC Gateway", facts.enabled, ::changeGateway)
            val clipboard = remember(tick) { GatewayDesktopPreferences.clipboardEnabled(activity) }
            GatewayToggle51("Clipboard · PC to phone", clipboard) { GatewayDesktopPreferences.setClipboardEnabled(activity, it); refresh() }
            Text("Passwords, codes and tokens stay blocked.", style = MaterialTheme.typography.bodySmall)
            val live = remember(tick) { LivePhoneMode.uiState(activity) }
            Text("Live phone", color = Color.White)
            com.cyclone.mobile.ui.v32.CycloneLiquidChoiceBar(
                options = listOf("On", "Pause", "Off"), selectedIndex = listOf(LivePhoneUiState.ON, LivePhoneUiState.PAUSED, LivePhoneUiState.OFF).indexOf(live),
                onSelect = { i -> LivePhoneMode.setPaused(activity, paused = i != 0, stopped = i == 2); refresh() },
            )
        }
        GatewayFold51("Connection details", "", technical, { technical = !technical }) {
            listOf("USB bridge" to if (facts.listening) "Ready" else "Not ready",
                "Phone control" to if (facts.control) "Ready" else "Not ready",
                "Protocol" to status.optString("protocolVersion").ifBlank { "Unknown" },
                "USB clients" to (session?.optInt("clientCount") ?: 0).toString(),
                "Trust" to facts.trust.ifBlank { "Unknown" },
                "Observation" to status.optString("semanticObservationState").ifBlank { "Unknown" },
                "Action authority" to status.optString("actionAuthorityState").ifBlank { "Unknown" }).forEach { (k, v) ->
                Row { Text(k, Modifier.weight(1f)); Text(v, style = MaterialTheme.typography.bodySmall) }
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            val legacyCode = remember(tick) { GatewayDesktopPairingManager.codeForUser() }
            if (legacyCode != null) {
                HorizontalDivider()
                Text("Legacy fallback", color = Color.White)
                Text("For an older companion only. Enter this code on your own PC or scan its QR.", style = MaterialTheme.typography.bodySmall)
                Text(legacyCode, color = Color.White, style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = {
                    val scanner = GmsBarcodeScanning.getClient(activity, GmsBarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build())
                    scanner.startScan().addOnSuccessListener {
                        val offer = it.rawValue?.let(GatewayDesktopPairingManager::offerQrPayload)
                        if (offer == null) note(GatewayViewPhase.UNAVAILABLE)
                        else activity.startActivity(GatewaySettingsActivity.reviewIntent(activity, fromQr = true, expectedQr = offer))
                        refresh()
                    }.addOnFailureListener { scanMessage = "Scanner unavailable. Enter the fallback code instead." }
                }) { Text("Scan fallback QR") }
            }
        }
        scanMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    if (forgetRecords) AlertDialog(onDismissRequest = { forgetRecords = false },
        title = { Text("Delete run records from this phone?") },
        text = { Text("Records your PC hasn't collected yet are gone for good. What is already on your PC stays there.") },
        confirmButton = { TextButton(onClick = { com.cyclone.mobile.record.RunRecords.forgetFinished(activity); forgetRecords = false; refresh() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { forgetRecords = false }) { Text("Cancel") } })
    if (revoke != null || revokeAll) {
        val candidate = revoke
        AlertDialog(onDismissRequest = { revoke = null; revokeAll = false },
            title = { Text(if (revokeAll) "Remove all paired PCs?" else "Remove ${candidate?.second?.ifBlank { "this PC" }}?") },
            text = { Text("Access ends. A new pairing and a new phone approval are required to reconnect.") },
            confirmButton = { TextButton(onClick = {
                if (revokeAll) { GatewayV33TrustManager.revokeAllLocal(activity); GatewayRuntime.disconnect() }
                else candidate?.let { GatewayV33TrustManager.revokeOneLocal(activity, it.first) }
                revoke = null; revokeAll = false; event = null; refresh()
            }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { revoke = null; revokeAll = false }) { Text("Cancel") } })
    }
}

@Composable private fun GatewayToggle51(label: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Color.White)
        CycloneLiquidToggle(on, set)
    }
}
/** "Last used 5 min ago" for a linked PC; the clock comes from the phone. */
internal fun linkedPcLastUsed(pc: GatewayTrustedPc, now: Long = System.currentTimeMillis()): String {
    val at = maxOf(pc.lastSessionAtMs, pc.createdAtMs)
    if (at <= 0L) return "Not used yet"
    val minutes = ((now - at).coerceAtLeast(0L) / 60_000L)
    return when {
        minutes < 1 -> "Last used just now"
        minutes < 60 -> "Last used $minutes min ago"
        minutes < 48 * 60 -> "Last used ${minutes / 60} h ago"
        else -> "Last used ${minutes / (24 * 60)} days ago"
    }
}
