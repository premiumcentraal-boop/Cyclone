package com.cyclone.mobile.gesture.driver91

import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import com.cyclone.mobile.CycloneAccessibilityService
import com.cyclone.mobile.DeviceState
import com.cyclone.mobile.PhoneToolError
import com.cyclone.mobile.PhoneToolErrorCode
import com.cyclone.mobile.PhoneToolException
import com.cyclone.mobile.UiBounds
import com.cyclone.mobile.agent.ObservationSurface
import com.cyclone.mobile.agent.SemanticCaptureBoundary
import com.cyclone.mobile.fastpath.MutationGrounding
import com.cyclone.mobile.gateway.GatewayObservation
import com.cyclone.mobile.gateway.GatewayObservationStore
import com.cyclone.mobile.policy.GateClassifier
import com.cyclone.mobile.ui.overlay.ClickGateIntercept
import com.cyclone.mobile.ui.overlay.OverlayGesturePassthrough
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Existing local owner mission → canonical executor → single foreground precision stroke.
 * No global setting, wire flag, second actuator, OS permission, learned route or game special case.
 * The 8.4 decision loop and independent post-action observation stay intact.
 */
internal object Driver91Foreground {
    const val VERSION = "9.1"
    private const val SESSION = "default-foreground"
    private const val TOOL = "phone.swipe"
    private const val LEASE_MS = 500L
    /**
     * How long the look before a gesture may take. It was 250 ms, and a long article takes 300 to 700: no swipe ever got
     * through there, however often it was tried. The windows are compared again right before the finger goes down.
     */
    internal const val MAX_CAPTURE_MS = 1_800L
    private const val CONTACT_MARGIN_PX = 8

    private class Ticket(val observation: GatewayObservation, val epoch: Long, val issuedAt: Long, val stopped: () -> Boolean) {
        var consumed = false
    }
    private val scoped = ThreadLocal<Ticket>()
    private val liveOwnerStop = ThreadLocal<() -> Boolean>()

    /** Only the typed native swipe callback binds the mission's stop check, never policy or geometry. */
    fun <T> withNativeStop(stopped: () -> Boolean, action: () -> T): T {
        check(liveOwnerStop.get() == null) { "Nested native motion boundary" }
        liveOwnerStop.set(stopped)
        try { return action() } finally { liveOwnerStop.remove() }
    }

    fun hasNativeStopBoundary(): Boolean = liveOwnerStop.get() != null

    /** Called only by the already-authorized on-device owner mission after its runtime policy check. */
    fun <T> withCurrentObservation(observation: GatewayObservation, action: () -> T): T {
        check(ordinaryForeground(observation)) { "Precision needs an ordinary owner foreground scope" }
        val previous = scoped.get()
        check(previous == null) { "Nested precision authority is not allowed" }
        val stopped = liveOwnerStop.get() ?: error("No live native mission state")
        scoped.set(Ticket(observation, DeviceState.controllerEpoch(), SystemClock.uptimeMillis(), stopped))
        try { return action() } finally { scoped.remove() }
    }

    /** Explicit curving/humanization, desktop/manual, background, raw pixels and non-default route are unchanged. */
    fun ordinaryForeground(observation: GatewayObservation): Boolean =
        observation.execution.sessionId == SESSION && observation.execution.displayId == 0 &&
            observation.payload.optJSONObject("plane")?.optString("kind") == "foreground"

    fun selected(params: JSONObject): Boolean = scoped.get() != null && eligible(params)

    fun eligible(params: JSONObject): Boolean =
        eligible(params.optString("direction"), params.optBoolean("guard"), params.optString("amount", "page"),
            params.optString("style"), params.optString("humanize"),
            params.has("x1") || params.has("y1") || params.has("x2") || params.has("y2"),
            params.has("workspaceId") || params.optJSONObject("executionContext")?.has("workspaceId") == true)

    /** Candidate fingerprint only for logging/settle. prepare still requires a new exact current capture. */
    fun expectedFingerprint(): String? = scoped.get()?.observation?.payload?.optString("accessibilityFingerprint")
        ?.takeIf(String::isNotBlank)

    fun eligible(direction: String, guarded: Boolean, amount: String, style: String, humanize: String,
        rawPixels: Boolean, workspace: Boolean): Boolean =
        guarded && !rawPixels && !workspace && direction.lowercase() in setOf("left", "right", "up", "down") &&
            amount in setOf("peek", "page") && style in setOf("", "straight-ish") &&
            humanize in setOf("", "auto", "off")

    class Prepared internal constructor(val plan: Driver91Paths.Plan, private val window: ObservationSurface,
        private val epoch: Long, private val createdAt: Long, private val stopped: () -> Boolean) {
        private val attempt = OneAttempt()

        fun stillOurs(service: CycloneAccessibilityService): Boolean = !stopped() && stillOwned(epoch) && sameService(service)
        /** Called immediately before the existing Android submission, even after overlay yielding. */
        fun beginOnce(service: CycloneAccessibilityService): Boolean {
            return attempt.take {
                val elapsed = SystemClock.uptimeMillis() - createdAt
                elapsed in 0 until LEASE_MS && stillOurs(service) &&
                    runCatching { sameWindows(surface(service), window) }.getOrDefault(false)
            }
        }
    }

    internal class OneAttempt {
        private val taken = java.util.concurrent.atomic.AtomicBoolean()
        fun take(authority: () -> Boolean): Boolean = taken.compareAndSet(false, true) && authority()
    }

    /** Call under the one canonical mutation lock and only after returning focus to the host app. */
    fun prepare(service: CycloneAccessibilityService, request: JSONObject): Prepared {
        val ticket = scoped.get() ?: reject(PhoneToolErrorCode.POLICY_DENIED, "No native precision request.")
        if (ticket.consumed || ticket.stopped() || !stillOwned(ticket.epoch) || !sameService(service))
            reject(PhoneToolErrorCode.HUMAN_HAS_CONTROL, "Input was stopped or returned to the owner.")
        ticket.consumed = true
        if (SystemClock.uptimeMillis() - ticket.issuedAt !in 0 until LEASE_MS)
            reject(PhoneToolErrorCode.STALE_ELEMENT, "Precision request expired before dispatch. Read the current screen.")
        val observed = ticket.observation
        val current = GatewayObservationStore.current()
            ?: reject(PhoneToolErrorCode.STALE_ELEMENT, "Current foreground observation was released.")
        val requestedId = request.optString("observationId")
        val evidence = observed.payload.optJSONObject("pageEvidence")
            ?: reject(PhoneToolErrorCode.STALE_ELEMENT, "Missing current window evidence.")
        val expectedWindow = evidence.optString("windowSignature")
        if (requestedId != observed.id || current.generation != observed.generation || !ordinaryForeground(current) ||
            expectedWindow.isBlank())
            reject(PhoneToolErrorCode.STALE_ELEMENT, "Precision gesture needs the same current foreground observation.")
        val start = SystemClock.uptimeMillis()
        val captured = try {
            SemanticCaptureBoundary.capture(
                surface = { surface(service) },
                semantic = { service.observe(markFresh = false) },
                // A page that never stands still (a score, an ad, a video) is still the same page. The windows must hold;
                // what lies under the finger's way is compared below.
                tolerateContentChange = true,
            )
        } catch (_: com.cyclone.mobile.agent.CaptureChanged) {
            reject(PhoneToolErrorCode.STALE_ELEMENT, "Window changed while reading gesture bounds.")
        }
        val snap = captured.semantic
        val window = captured.surface
        if (captured.endMs - start !in 0..MAX_CAPTURE_MS)
            reject(PhoneToolErrorCode.STALE_ELEMENT, "This page took too long to read just before the gesture. No movement sent; try again.")
        if (!MutationGrounding.scrollMatches(requestedId, current.id, observed.page.packageName, snap.packageName,
                SESSION, 0, current.execution.sessionId, current.execution.displayId) ||
            observed.page.packageName != snap.packageName || window.windowSignature != expectedWindow ||
            SemanticCaptureBoundary.windowSignature(snap.windows) != window.windowSignature ||
            snap.screenWidth != window.width || snap.screenHeight != window.height ||
            window.rotation != evidence.optInt("rotation", -1) ||
            window.width != evidence.optInt("captureWidth", -1) || window.height != evidence.optInt("captureHeight", -1) ||
            // Existing secure host, permission and overlay flow still owns these surfaces.
            snap.packageName.isNullOrBlank() || snap.packageName == service.packageName || snap.packageName == "android" ||
            snap.packageName?.endsWith(".permissioncontroller") == true) {
            reject(PhoneToolErrorCode.STALE_ELEMENT, "The observed app or viewport changed. Read the screen before moving.")
        }
        val host = snap.windows.singleOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.active && it.focused }
            ?: reject(PhoneToolErrorCode.STALE_ELEMENT, "No single active app window owns the gesture surface.")

        if (snap.nodes.none { it.visibleToUser && it.path == "0" && it.windowId == host.id })
            reject(PhoneToolErrorCode.STALE_ELEMENT, "Current app view is not independently observable.")
        val region = request.optJSONObject("region") ?: reject(PhoneToolErrorCode.INVALID_REQUEST, "Missing gesture region.")
        val amount = if (request.optString("amount") == "peek") Driver91Paths.Travel.SHORT else Driver91Paths.Travel.PAGE
        val duration = when (request.optString("speed", "normal")) {
            "flick" -> 120L
            "normal" -> 180L
            "gentle" -> 290L
            else -> reject(PhoneToolErrorCode.INVALID_REQUEST, "Unknown gesture pace.")
        }
        val draft = try {
            val viewport = Driver91Paths.Rect(0, 0, window.width, window.height)
            val bounds = Driver91Paths.Rect(region.optInt("left", -1), region.optInt("top", -1),
                region.optInt("right", -1), region.optInt("bottom", -1))
            require(inside(bounds, host.bounds))
            val direction = Driver91Paths.Direction.valueOf(request.optString("direction").uppercase())
            Driver91Paths.plan(Driver91Paths.Cardinal(direction, duration, amount), viewport, bounds, 0)
        } catch (_: IllegalArgumentException) {
            reject(PhoneToolErrorCode.INVALID_REQUEST, "Gesture region does not fit the active foreground viewport.")
        }
        val stroke = footprint(draft)
        val seen = observed.payload.optJSONObject("rawAccessibility")?.optJSONArray("nodes")
        // Android gives the whole movement to what lies where the finger lands; what it passes later is only passed.
        val lands = draft.vertices().first().let { Driver91Paths.Rect(floor(it.x()).toInt() - CONTACT_MARGIN_PX, floor(it.y()).toInt() - CONTACT_MARGIN_PX,
            ceil(it.x()).toInt() + CONTACT_MARGIN_PX, ceil(it.y()).toInt() + CONTACT_MARGIN_PX) }
        val sideways = draft.vertices().let { v -> kotlin.math.abs(v.last().x() - v.first().x()) > kotlin.math.abs(v.last().y() - v.first().y()) }
        if (observed.payload.optString("accessibilityFingerprint").let { it.isBlank() || it != snap.fingerprint } &&
            (!MutationGrounding.sameUnder(seen, snap.nodes, lands.left(), lands.top(), lands.right(), lands.bottom()) ||
                sideways && !MutationGrounding.sameWords(seen, snap.nodes, stroke.left(), stroke.top(), stroke.right(), stroke.bottom(), rowsOnly = false)))
            reject(PhoneToolErrorCode.STALE_ELEMENT, "What lies under the gesture changed. Read the screen before moving.")
        // Another app's window over the page comes and goes (a keyboard closing, a short message): that is an old look, not a "no".
        snap.windows.firstOrNull { it.id != host.id && it.layer >= host.layer && crosses(stroke, it.bounds) }?.let {
            com.cyclone.mobile.record.StepClock.say("refused", "window ${it.id} type ${it.type} layer ${it.layer} ${it.bounds} over the gesture")
            reject(PhoneToolErrorCode.STALE_ELEMENT, "Another window lies over the gesture; no movement sent. Read the screen before moving.")
        }
        if (!inside(stroke, host.bounds)) reject(PhoneToolErrorCode.POLICY_DENIED, "The gesture leaves the app's window; no movement sent.")
        // Cyclone's own glass grew after the look (the owner is typing, a choice unfolds): an old look too, not a "no". Told
        // that it was forbidden, the mind stopped moving a page the owner had not said anything about.
        if (OverlayGesturePassthrough.overlaps(floatArrayOf(stroke.left().toFloat(), stroke.top().toFloat(),
                stroke.right().toFloat(), stroke.bottom().toFloat()))) {
            reject(PhoneToolErrorCode.STALE_ELEMENT, "Cyclone's own bar lies over the gesture; no movement sent. Read the screen before moving.")
        }
        val startPoint = draft.vertices().first()
        // A gesture along a protected control is not equivalent to an approved click at its start.
        // Fail closed rather than treating one endpoint/approval as permission for a whole path.
        if (snap.nodes.any { node -> node.visibleToUser && node.windowId == host.id && crosses(stroke, node.bounds) &&
                (node.password || (node.enabled && (node.clickable || node.longClickable || node.editable) &&
                    GateClassifier.classify(TOOL, ClickGateIntercept.labelsFor(node)) != null)) }) {
            reject(PhoneToolErrorCode.POLICY_DENIED, "This gesture crosses a protected control; use a precise verified action.")
        }
        // Existing GATE classifies the exact final start point, not a pre-9.1 randomized coordinate.
        service.guardPointFromCurrentCapture(TOOL, startPoint.x().toFloat(), startPoint.y().toFloat(), snap)
        if (ticket.stopped() || !stillOwned(ticket.epoch) || !sameWindows(surface(service), window))
            reject(PhoneToolErrorCode.STALE_ELEMENT, "The app changed while checking the gesture; no movement sent.")
        return Prepared(draft, window, ticket.epoch, captured.endMs, ticket.stopped)
    }

    private fun footprint(p: Driver91Paths.Plan) = Driver91Paths.Rect(
        floor(p.vertices().minOf { it.x() }).toInt() - CONTACT_MARGIN_PX,
        floor(p.vertices().minOf { it.y() }).toInt() - CONTACT_MARGIN_PX,
        ceil(p.vertices().maxOf { it.x() }).toInt() + CONTACT_MARGIN_PX + 1,
        ceil(p.vertices().maxOf { it.y() }).toInt() + CONTACT_MARGIN_PX + 1,
    )
    private fun crosses(x: Driver91Paths.Rect, b: UiBounds): Boolean =
        x.left() < b.right && x.right() > b.left && x.top() < b.bottom && x.bottom() > b.top
    private fun inside(x: Driver91Paths.Rect, b: UiBounds): Boolean =
        x.left() >= b.left && x.right() <= b.right && x.top() >= b.top && x.bottom() <= b.bottom
    private fun stillOwned(epoch: Long): Boolean =
        DeviceState.controller == DeviceState.Controller.AGENT && DeviceState.controllerEpoch() == epoch &&
            !DeviceState.requireFreshObservation && !Thread.currentThread().isInterrupted &&
            com.cyclone.mobile.runtime.workspaces.Layer2Workspaces.engine.holder() == null &&
            com.cyclone.mobile.ui.overlay.OverlayChromeRuntime.snapshot().state != com.cyclone.mobile.ui.overlay.OverlayChromeState.GATE
    private fun sameService(service: CycloneAccessibilityService): Boolean =
        CycloneAccessibilityService.instance === service && DeviceState.accessibilityConnected
    /** The same windows, size and rotation. Only the count of content changes may have moved on. */
    internal fun sameWindows(now: ObservationSurface, then: ObservationSurface): Boolean = now.copy(revision = 0) == then.copy(revision = 0)
    private fun surface(service: CycloneAccessibilityService): ObservationSurface =
        service.observationSurface(SESSION, 0, "driver91", null)
    private fun reject(code: PhoneToolErrorCode, message: String): Nothing =
        throw PhoneToolException(PhoneToolError(code, message))
}
