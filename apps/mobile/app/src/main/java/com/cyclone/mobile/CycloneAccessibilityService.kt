package com.cyclone.mobile

import com.cyclone.mobile.ui.overlay.tracefield.TraceActKind
import com.cyclone.mobile.ui.overlay.tracefield.TraceFieldCaptureGate
import com.cyclone.mobile.ui.overlay.tracefield.TraceFieldRuntime as TraceField
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.cyclone.mobile.applearner.AppLearnerRuntime
import com.cyclone.mobile.automation.AutomationRuntime
import com.cyclone.mobile.automation.Selector as AutomationSelector
import com.cyclone.mobile.guided.GuidedRecorderOverlayController
import com.cyclone.mobile.guided.RoutineTeachingOverlayRuntime
import com.cyclone.mobile.gesture.HumanizePreference
import com.cyclone.mobile.gesture.RuntimeGestureKind
import com.cyclone.mobile.ui.overlay.ClickGateIntercept
import com.cyclone.mobile.ui.overlay.GateBlockedException
import com.cyclone.mobile.ui.overlay.OverlayChromeObservation
import com.cyclone.mobile.ui.overlay.OverlayChromeRuntime
import com.cyclone.mobile.ui.overlay.OverlayChromeState
import com.mobilerun.portal.diagnostics.CycloneProcessDiagnostics
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors

class CycloneAccessibilityService : AccessibilityService() {
    data class ScreenshotArtifact(
        val file: File,
        val width: Int,
        val height: Int,
        val crop: UiBounds?,
        val timestampMs: Long,
        val liveFrame: com.cyclone.mobile.ai.vision.live.LiveFrame? = null,
        val displayBounds: UiBounds? = null,
        val capturedAtMonotonicMs: Long? = null,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("filePath", file.absolutePath)
            .put("bytes", file.length())
            .put("width", width)
            .put("height", height)
            .put("timestampMs", timestampMs)
            .put("crop", crop?.toJson() ?: JSONObject.NULL)
            .put("displayBounds", (displayBounds ?: crop)?.toJson() ?: JSONObject.NULL)
            .put("sessionId", liveFrame?.sessionId ?: "default-foreground")
            .put("displayId", liveFrame?.displayId ?: 0)
            .put("frameId", liveFrame?.frameId ?: JSONObject.NULL)
            .put("capturedAtMonotonicMs", liveFrame?.capturedAtMonotonicMs ?: capturedAtMonotonicMs ?: JSONObject.NULL)
            .put("source", liveFrame?.source?.name ?: "ACCESSIBILITY_SCREENSHOT")
    }

    private val screenshotExecutor = Executors.newSingleThreadExecutor()
    private val pictureWriter = Executors.newSingleThreadExecutor()
    private var nextShotAt = 0L
    private val runtimeInitExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var automationRuntimeReady = false
    @Volatile private var appLearnerRuntimeReady = false
    private var lastAutomationPackage: String? = null
    private var guidedOverlay: GuidedRecorderOverlayController? = null
    private val observationRevisions = java.util.concurrent.ConcurrentHashMap<Int, java.util.concurrent.atomic.AtomicLong>()
    private val sensitiveEditableHint = Regex(
        "(?i)(password|passcode|passwd|secret|otp|one.?time|verification.?code|cvv|cvc|card.?number|pin|api.?key|token)"
    )

    /** Window metadata only: this must never traverse semantic children. Overlay chrome is excluded. */
    fun observationSurface(sessionId: String, displayId: Int, scope: String, profileId: Int?): com.cyclone.mobile.agent.ObservationSurface {
        val display = getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(displayId)
            ?: error("DISPLAY_GONE")
        val metrics = createDisplayContext(display).resources.displayMetrics
        val listed = windowsOnAllDisplays.get(displayId).orEmpty()
        val signature = com.cyclone.mobile.agent.SemanticCaptureBoundary.windowSignature(listed.map { window ->
                val bounds = Rect().also { window.getBoundsInScreen(it) }
                UiWindowSnapshot(window.id, "", window.type, window.layer, window.isActive, window.isFocused,
                    UiBounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
            })
        return com.cyclone.mobile.agent.ObservationSurface(sessionId, displayId, scope, signature,
            metrics.widthPixels, metrics.heightPixels, display.rotation,
            observationRevisions.computeIfAbsent(displayId) { java.util.concurrent.atomic.AtomicLong() }.get(), profileId)
    }

    private fun recordObservationEvent(event: AccessibilityEvent, listed: android.util.SparseArray<List<AccessibilityWindowInfo>>) {
        val owner = (0 until listed.size()).firstOrNull { i -> listed.valueAt(i).any { it.id == event.windowId } }
        val window = owner?.let { listed.valueAt(it).first { window -> window.id == event.windowId } }
        if (window?.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return
        // A floating video plays on all the time; where it stands is part of the window signature.
        if (window?.isInPictureInPictureMode == true) return
        if (window != null && owner != null) {
            // Alpha 109: the status bar and the closed notification shade tick all the time; they are not the task's screen.
            val siblings = listed.valueAt(owner)
            val bounds = Rect().also { window.getBoundsInScreen(it) }
            val display = Rect().also { union -> siblings.forEach { w -> union.union(Rect().also { r -> w.getBoundsInScreen(r) }) } }
            if (!TaskSurfaceWindows.changesTaskRead(window.type, window.isActive, window.isFocused, bounds.width(), bounds.height(),
                    display.width(), display.height())) return
        }
        if (window == null && event.packageName?.toString() == packageName &&
            preferredForegroundRoot(listed.get(0).orEmpty())?.packageName?.toString() != packageName) return
        // A removed or unidentified window cannot safely be assigned to one display.
        val displays = owner?.let { listOf(listed.keyAt(it)) } ?: observationRevisions.keys.toList()
        displays.forEach { displayId ->
            observationRevisions.computeIfAbsent(displayId) { java.util.concurrent.atomic.AtomicLong() }.incrementAndGet()
        }
    }

    companion object {
        private const val PASTE_SETTLE_MS = 150L
        /** How long a web page is searched for words past the edge. */
        private const val SEEK_MS = 8_000L
        private const val BETTER_MS = 1_500L
        private const val SHOT_SPACING_MS = 340L
        /** Alpha 93: the wait before a typed field is read back a second time. */
        private const val TYPE_SETTLE_MS = 150L
        // Plan 52: how long Cyclone waits for the keyboard (or its input connection) after touching a field.
        private const val KEYBOARD_WAIT_MS = 700L
        private const val OPENED_WAIT_MS = 500L
        /** How long the foreground task's package is reused between structural events. */
        private const val HOST_TTL_MS = 1_000L
        @Volatile var instance: CycloneAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        DeviceState.accessibilityConnected = true
        com.cyclone.mobile.runtime.safe.SafeStartupGate.whenReady {
            android.os.Handler(mainLooper).post { if (instance === this) connectReadyRuntimes() }
        }
    }

    private fun connectReadyRuntimes() {
        CycloneProcessDiagnostics.install(applicationContext)
        CycloneProcessDiagnostics.markStage(this, "primary.accessibility.onServiceConnected")
        instance = this
        // Plan 52: the owner's Hands choice (Precise / Natural / Relaxed, hand, typos) for every gesture and key.
        runCatching { com.cyclone.mobile.gesture.HandsSettings.apply(applicationContext) }
        DeviceState.accessibilityConnected = true
        DeviceState.addLog("Accessibility connected")

        runCatching { OverlayChromeRuntime.attach(this) }
        runCatching { connectGlassSource() }
            .onFailure { CycloneProcessDiagnostics.recordNonFatal(this, "primary.accessibility.overlay.attach", it) }
        // Alpha 95: Driver mode's orb attaches on its own (it used to come only at the end of the chrome's attach).
        runCatching { com.cyclone.mobile.ui.overlay.DriverOverlay.attach(this) }
            .onFailure { CycloneProcessDiagnostics.recordNonFatal(this, "primary.accessibility.drive.attach", it) }
        // A Cyclone Mind mission cut off by a crash or process death minutes ago continues once the phone is reachable.
        val app = applicationContext
        runCatching { com.cyclone.mobile.link.PhoneLinkRuntime.sync(app) }
        Thread({ runCatching { Thread.sleep(3_000); com.cyclone.mobile.mind.mission.MindMissions.onServiceReady(app) } }, "cyclone-mind-recover").start()
        runCatching { com.cyclone.mobile.ui.overlay.tracefield.TraceFieldRuntime.attach(this) }
            .onFailure { CycloneProcessDiagnostics.recordNonFatal(this, "primary.accessibility.tracefield.attach", it) }

        // Android owns this callback boundary. Optional Cyclone runtimes are deliberately initialized
        // away from it so a corrupt DB, migration issue, legacy bridge config, or app-learning bug can
        // never make the AccessibilityService itself fail to connect.
        runCatching {
            runtimeInitExecutor.execute {
                automationRuntimeReady = runCatching {
                    CycloneProcessDiagnostics.markStage(applicationContext, "primary.runtime.automation.init")
                    AutomationRuntime.initialize(applicationContext)
                    true
                }.onFailure {
                    CycloneProcessDiagnostics.recordNonFatal(applicationContext, "primary.runtime.automation.init", it)
                    DeviceState.addLog("Automation runtime disabled after safe initialization failure")
                }.getOrDefault(false)

                appLearnerRuntimeReady = runCatching {
                    CycloneProcessDiagnostics.markStage(applicationContext, "primary.runtime.applearner.init")
                    AppLearnerRuntime.initialize(applicationContext)
                    true
                }.onFailure {
                    CycloneProcessDiagnostics.recordNonFatal(applicationContext, "primary.runtime.applearner.init", it)
                    DeviceState.addLog("App Learner disabled after safe initialization failure")
                }.getOrDefault(false)

                CycloneProcessDiagnostics.markStage(
                    applicationContext,
                    "primary.runtime.ready.a${if (automationRuntimeReady) 1 else 0}.l${if (appLearnerRuntimeReady) 1 else 0}",
                )
            }
        }.onFailure {
            CycloneProcessDiagnostics.recordNonFatal(this, "primary.runtime.executor.submit", it)
        }
    }

    /** The home screen apps: never shown as "the app Cyclone works in". */
    private val homePackages: Set<String> by lazy {
        com.cyclone.mobile.mind.HomeSafety.installed(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (com.cyclone.mobile.runtime.safe.SafeStartupGate.blocked) return
        event ?: return
        // This runs on the main thread for every screen event (hundreds a second in a busy app): read Android's window
        // list once per event, and resolve the foreground task's root (one call per window) only when the screen's
        // structure changed. A freeze here is what the PC used to see as a lost phone (alpha 87).
        val listed = runCatching { windowsOnAllDisplays }.getOrNull() ?: return
        // Another app's screen moved under the glass: withhold the old picture until it settles (never Cyclone's own).
        if (com.cyclone.mobile.ui.overlay.water.GlassSource.watching && event.packageName?.toString() != packageName &&
            (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)) {
            com.cyclone.mobile.ui.overlay.water.GlassSource.screenChanged()
        }
        runCatching { recordObservationEvent(event, listed) }
        val front = listed.get(0).orEmpty()
        // Background windows must not update the global foreground package, learning or UI state.
        if (event.windowId != -1 && front.none { it.id == event.windowId }) return
        try {
            val packageName = event.packageName?.toString()?.takeIf { it.isNotBlank() }
            val eventWindow = front.firstOrNull { it.id == event.windowId }
            val structural = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
            val refreshed = structural || hostStale(front)
            val host = if (refreshed) preferredForegroundRoot(front).also { rememberHost(front, it) } else null
            if (refreshed) com.cyclone.mobile.ui.overlay.water.GlassSource.frontWindow(host?.windowId)
            val hostPackage = if (refreshed) host?.packageName?.toString() else rememberedHostPackage
            if (!TaskSurfaceWindows.eventBelongsToTask(eventWindow?.type, packageName.orEmpty(), hostPackage)) return
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                host?.packageName?.toString()?.let {
                    DeviceState.currentPackage = it
                    // The working status shows the app Cyclone works in, not the home screen or Cyclone itself.
                    com.cyclone.mobile.ui.overlay.WorkingApp.seen(it, homePackages)
                }
                host?.className?.toString()?.let { DeviceState.currentClassName = it }
            }
            DeviceState.lastUiEventAtMs = System.currentTimeMillis()

            if (automationRuntimeReady) {
                runCatching {
                    if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && packageName != null && packageName != lastAutomationPackage) {
                        lastAutomationPackage = packageName
                        AutomationRuntime.onAppOpened(this, packageName)
                    }
                    if (AutomationRuntime.recorder.isRecording()) {
                        when (event.eventType) {
                            AccessibilityEvent.TYPE_VIEW_CLICKED -> event.source?.let { AutomationRuntime.recorder.recordClick(automationSelector(it)) }
                            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> event.source?.let { AutomationRuntime.recorder.recordText(automationSelector(it)) }
                            AccessibilityEvent.TYPE_VIEW_SCROLLED -> AutomationRuntime.recorder.recordScroll("forward")
                        }
                    }
                }.onFailure {
                    CycloneProcessDiagnostics.recordNonFatal(this, "primary.accessibility.event.automation", it)
                    DeviceState.addLog("Automation accessibility event failed safely")
                }
            }

            if (appLearnerRuntimeReady) {
                runCatching { AppLearnerRuntime.onAccessibilityEvent(event) }
                    .onFailure {
                        CycloneProcessDiagnostics.recordNonFatal(this, "primary.accessibility.event.applearner", it)
                        DeviceState.addLog("App Learner accessibility event failed safely")
                    }
            }
        } catch (error: Throwable) {
            // Never let application logic escape an Android AccessibilityService callback. A failure is
            // diagnosable and feature-local; the phone-control service remains bound and usable.
            CycloneProcessDiagnostics.recordNonFatal(this, "primary.accessibility.event.boundary", error)
            DeviceState.addLog("Accessibility event rejected safely")
        }
    }

    // Android sends onInterrupt when an app asks accessibility feedback (speech) to stop. It is not a loss of the
    // service, so background screens stay; only onDestroy (the service really going away) ends them.
    override fun onInterrupt() = Unit

    /**
     * Glass over other apps bends a picture of the app window below (GlassSource): Android 14's window capture of
     * that window alone, never Cyclone's own windows. Memory only. Looks never take a screenshot while an agent acts.
     */
    private fun connectGlassSource() {
        if (Build.VERSION.SDK_INT < 34) return
        com.cyclone.mobile.ui.overlay.water.GlassSource.connect(
            busy = {
                // Work that is really going on. The controller alone says only that an agent may act, and that is so on a
                // phone at rest too: read as "busy" it kept the glass without its picture whenever no task ran.
                com.cyclone.mobile.mind.mission.MindMissions.live.value?.status?.live == true ||
                    com.cyclone.mobile.runtime.background.WorkspaceTasks.state.value?.let { it.foreground && it.working } == true ||
                    (DeviceState.controller == DeviceState.Controller.AGENT &&
                        com.cyclone.mobile.ui.overlay.OverlayGesturePassthrough.injectedRecently())
            },
            wallpaper = {
                android.app.WallpaperManager.getInstance(this)
                    .getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)?.let { colours ->
                        val hints = colours.colorHints
                        com.cyclone.mobile.ui.overlay.water.ClearGlass.wallpaper(
                            listOfNotNull(colours.primaryColor, colours.secondaryColor, colours.tertiaryColor).map { it.toArgb() },
                            dark = when {
                                hints and android.app.WallpaperColors.HINT_SUPPORTS_DARK_THEME != 0 -> true
                                hints and android.app.WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0 -> false
                                else -> null
                            })
                    }
            },
        ) { callback ->
            val id = foregroundTaskWindowId() ?: return@connect false
            val window = windowsOnAllDisplays.get(0).orEmpty().firstOrNull { it.id == id } ?: return@connect false
            if (window.root?.packageName?.toString() == packageName) return@connect false
            val rect = android.graphics.Rect().also { window.getBoundsInScreen(it) }
            com.cyclone.mobile.ui.overlay.water.GlassSource.pendingOrigin =
                androidx.compose.ui.unit.IntOffset(rect.left, rect.top)
            com.cyclone.mobile.ui.overlay.water.GlassSource.pendingWindow = id
            takeScreenshotOfWindow(id, screenshotExecutor, callback)
            true
        }
    }

    override fun onDestroy() {
        runCatching { com.cyclone.mobile.ui.overlay.water.GlassSource.disconnect() }
        com.cyclone.mobile.runtime.background.WorkspaceRuntime.invalidateAll()
        CycloneProcessDiagnostics.markStage(this, "primary.accessibility.onDestroy")
        runCatching { guidedOverlay?.dismiss() }
            .onFailure { CycloneProcessDiagnostics.recordNonFatal(this, "primary.accessibility.destroy.guided", it) }
        guidedOverlay = null
        runCatching { OverlayChromeRuntime.detach() }
            .onFailure { CycloneProcessDiagnostics.recordNonFatal(this, "primary.accessibility.destroy.overlay", it) }
        runCatching { com.cyclone.mobile.ui.overlay.DriverOverlay.detach() }
        runCatching { com.cyclone.mobile.ui.overlay.tracefield.TraceFieldRuntime.detach() }
            .onFailure { CycloneProcessDiagnostics.recordNonFatal(this, "primary.accessibility.destroy.tracefield", it) }
        runCatching { RoutineTeachingOverlayRuntime.dismiss() }
            .onFailure { CycloneProcessDiagnostics.recordNonFatal(this, "primary.accessibility.destroy.teaching", it) }
        instance = null
        automationRuntimeReady = false
        appLearnerRuntimeReady = false
        DeviceState.accessibilityConnected = false
        runCatching { runtimeInitExecutor.shutdownNow() }
        runCatching { screenshotExecutor.shutdownNow() }
        runCatching { pictureWriter.shutdown() }
        super.onDestroy()
    }

    /** Opens Cyclone V2.4+'s floating teach-a-routine bubble over any app. */
    fun showGuidedRecorderOverlay() {
        if (guidedOverlay == null) guidedOverlay = GuidedRecorderOverlayController(this)
        guidedOverlay?.show()
    }

    fun hideGuidedRecorderOverlay() {
        guidedOverlay?.dismiss()
        guidedOverlay = null
    }

    /** What a box asks for when the app only draws it inside, kept while something is typed in it. */
    private val boxHints = com.cyclone.mobile.policy.BoxHints()

    /** [whole] also reads what was scrolled past the edge of a web page ([PastTheEdge]): for a check that must know every field. */
    fun observe(markFresh: Boolean = true, whole: Boolean = false): UiSnapshot {
        if (markFresh) waitForUiQuiet()
        var root = preferredForegroundRoot()
        // A focused Ask window can make Android's permission-dialog root unreadable. Yield only
        // when the ordinary host read is empty; never hide the owner's secure input card.
        if (root == null && !com.cyclone.mobile.ui.overlay.OverlayGesturePassthrough.active() &&
            DeviceState.controller == DeviceState.Controller.AGENT &&
            com.cyclone.mobile.secrets.SecretsCardRuntime.state.value?.visible != true) {
            // Rare (an unreadable host, e.g. a permission dialog): this one still hides, to be sure the read works.
            return com.cyclone.mobile.ui.overlay.OverlayGesturePassthrough.withHostPassthrough {
                observe(markFresh, whole)
            }
        }
        val past = if (whole) null else Past()
        val metrics = resources.displayMetrics
        val nodes = mutableListOf<UiNodeSnapshot>()
        val consumedWindows = mutableSetOf<Int>()
        root?.let { first ->
            collectNode(first, "0", null, 0, nodes, past = past)
            // Android hands out its stored copy of a page until the app reports a change. A page that was read in the moment it
            // was still empty, of an app that reports nothing, stayed empty for as long as it was open. Then the copy is dropped.
            if (com.cyclone.mobile.agent.SemanticCaptureBoundary.tellsNothing(nodes) && clearCache()) preferredForegroundRoot()?.let { again ->
                val had = nodes.size
                nodes.clear()
                collectNode(again, "0", null, 0, nodes, past = past)
                root = again
                com.cyclone.mobile.record.StepClock.say("reread", "$had -> ${nodes.size}")
            }
            consumedWindows += (root ?: first).windowId
        }
        includeSiblingApplicationWindows(nodes, consumedWindows, root?.packageName?.toString().orEmpty(), past)
        boxHints.fill(nodes)
        AccessibilityRoles.foldInto(nodes)
        val windowsSnapshot = com.cyclone.mobile.agent.SemanticCaptureBoundary.pageInUse(windowsOnAllDisplays.get(0).orEmpty().map { window ->
            val rect = Rect().also { window.getBoundsInScreen(it) }
            UiWindowSnapshot(
                id = window.id,
                title = window.title?.toString().orEmpty(),
                type = window.type,
                layer = window.layer,
                active = window.isActive,
                focused = window.isFocused,
                bounds = UiBounds(rect.left, rect.top, rect.right, rect.bottom),
            )
        }).filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.toMutableList()
        val asked = AndroidAsks.look(AndroidAsks.find(windowsSnapshot, root == null && nodes.isEmpty(), metrics.widthPixels, metrics.heightPixels),
            root?.packageName?.toString(), android.os.SystemClock.uptimeMillis())
        OverlayChromeObservation.appendChrome(
            nodes,
            windowsSnapshot,
            OverlayChromeRuntime.snapshot(),
            metrics.widthPixels,
            metrics.heightPixels,
        )
        val packageName = root?.packageName?.toString()?.takeIf { it.isNotBlank() }
        val fingerprint = screenFingerprint(packageName, nodes)
        val snapshot = UiSnapshot(
            packageName = packageName,
            className = root?.className?.toString(),
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
            timestampMs = System.currentTimeMillis(),
            fingerprint = fingerprint,
            controller = DeviceState.controller.name.lowercase(),
            windows = windowsSnapshot,
            nodes = nodes,
            pastTheEdge = past?.left ?: 0,
            androidAsks = asked?.title,
        )
        asked?.let { com.cyclone.mobile.record.StepClock.say("android_asks", it.title) }
        past?.left?.takeIf { it > 0 }?.let { com.cyclone.mobile.record.StepClock.say("past_the_edge", it) }
        if (markFresh) {
            DeviceState.markObserved()
            TraceField.observed(fingerprint)
        }
        return snapshot
    }

    /** Reads only windows returned for this display; never uses rootInActiveWindow. */
    fun observeDisplay(displayId: Int, targetPackage: String): UiSnapshot {
        require(displayId > 0)
        val display = getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(displayId)
            ?: error("DISPLAY_GONE")
        val listed = windowsOnAllDisplays.get(displayId).orEmpty()
        // Plan 28: the display is Cyclone's alone, so whatever is on top there is part of the task: the app itself, or a
        // permission dialog, share sheet or sign-in page it opened. The top application window leads the snapshot.
        val roots = listed.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }.mapNotNull { it.root }
            .filter { it.packageName?.toString() != packageName }
        val root = roots.firstOrNull()
            ?: error("BACKGROUND_MODE_UNAVAILABLE: no target Accessibility window on this display")
        val shownPackage = root.packageName?.toString() ?: targetPackage
        val nodes = mutableListOf<UiNodeSnapshot>()
        val ownedWindows = listed.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
        ownedWindows.forEach { window ->
            window.root?.takeIf { it.packageName?.toString() != packageName }?.let {
                collectNode(it, "w${window.id}/0", null, 0, nodes)
            }
        }
        val metrics = createDisplayContext(display).resources.displayMetrics
        val folded = AccessibilityRoles.foldTalkBackHosts(nodes)
        return UiSnapshot(shownPackage, root.className?.toString(), metrics.widthPixels, metrics.heightPixels,
            System.currentTimeMillis(), screenFingerprint(shownPackage, folded), "agent",
            ownedWindows.map { window ->
                val rect = Rect().also { window.getBoundsInScreen(it) }
                UiWindowSnapshot(window.id, window.title?.toString().orEmpty(), window.type, window.layer,
                    window.isActive, window.isFocused, UiBounds(rect.left, rect.top, rect.right, rect.bottom))
            }, folded)
    }

    fun find(selector: ElementSelector, limit: Int = 20): List<SelectorMatch> =
        SelectorEngine.resolve(observe(markFresh = false), selector, limit)

    fun click(
        selector: ElementSelector,
        humanize: HumanizePreference = HumanizePreference.AUTO,
        commandId: String? = null,
    ): Boolean {
        if (!agentCanAct()) return false
        val clicked = clickResolved(selector, humanize, commandId)
        if (!clicked) TraceField.recovering()
        return clicked
    }

    private fun clickResolved(
        selector: ElementSelector,
        humanize: HumanizePreference,
        commandId: String?,
    ): Boolean {
        repeat(2) {
            val snapshot = observe(markFresh = false)
            val match = SelectorEngine.resolve(snapshot, selector, 1).firstOrNull() ?: return@repeat
            val snapshotNode = match.node
            val node = liveNodeAtSnapshotPath(snapshotNode) ?: return@repeat
            if (!sameNode(snapshotNode, node)) return@repeat
            val activation = AccessibilityRoles.resolveActivationTarget(snapshot.nodes, snapshotNode)
            val labels = ClickGateIntercept.labelsFor(snapshotNode, activation, selector, packageName = snapshot.packageName)
            val decision = ClickGateIntercept.decide("phone.click", labels, OverlayChromeRuntime.snapshot().state,
                onlySearches = holdsForWholePage(snapshot) { com.cyclone.mobile.policy.SearchBar.owns(it, snapshotNode) ||
                    com.cyclone.mobile.policy.KeyPad.erases(it, snapshotNode) })
            if (!decision.performClick) {
                if (decision.enterGate && decision.gateClass != null) {
                    OverlayChromeRuntime.enterGate(decision.gateClass)
                }
                throw GateBlockedException(decision.gateClass)
            }
            TraceField.targeted(activation.bounds, activation.path)
            TraceField.acted(TraceActKind.TAP, activation.bounds.centerX, activation.bounds.centerY)
            // Plan 52: with Natural hands, a plainly visible, uncovered control is pressed with a finger (after the
            // approval check above) instead of ACTION_CLICK. The channel is chosen here, once: a press that changes
            // nothing is never followed by a semantic click, and anything doubtful keeps the semantic path below.
            val touchFirst = com.cyclone.mobile.gesture.TouchFirst.decide(
                snapshot, activation, com.cyclone.mobile.gesture.Hands.style, humanize,
            )
            if (touchFirst == com.cyclone.mobile.gesture.TouchFirst.Verdict.TOUCH) {
                return HumanGestureDispatch.tap(
                    service = this,
                    x = activation.bounds.centerX,
                    y = activation.bounds.centerY,
                    preference = com.cyclone.mobile.gesture.TouchFirst.touchPreference(humanize),
                    kind = RuntimeGestureKind.FALLBACK_TAP,
                    commandId = commandId,
                    targetBounds = activation.bounds,
                    mode = "touch_first",
                )
            }
            val targetLive = if (activation.path == snapshotNode.path) {
                node
            } else {
                liveNodeAtSnapshotPath(activation)?.takeIf { sameNode(activation, it) } ?: node
            }
            if (AccessibilityRoles.shouldPreferActivatableRelative(snapshotNode) &&
                clickActivatableRelative(node)
            ) {
                return true
            }
            if (targetLive !== node && activateNode(targetLive, activation.role)) return true
            val liveActions = accessibilityActionNames(targetLive)
            val preferHost = AccessibilityRoles.preferClickableAncestor(
                activation.role, targetLive.isClickable, liveActions,
            )
            if (preferHost && clickActivatableAncestor(targetLive)) return true
            if (activateNode(targetLive, activation.role)) return true
            if (!preferHost && clickActivatableAncestor(targetLive)) return true
            return HumanGestureDispatch.tap(
                service = this,
                x = activation.bounds.centerX,
                y = activation.bounds.centerY,
                preference = humanize,
                kind = RuntimeGestureKind.FALLBACK_TAP,
                commandId = commandId,
                targetBounds = activation.bounds,
            )
        }
        com.cyclone.mobile.record.StepClock.say("press", "the control was not found again just before the press")
        return false
    }

    private fun activateNode(node: AccessibilityNodeInfo, role: String): Boolean {
        if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        if (role.equals("tab", ignoreCase = true) && node.performAction(AccessibilityNodeInfo.ACTION_SELECT)) return true
        return false
    }

    private fun clickActivatableRelative(node: AccessibilityNodeInfo): Boolean {
        fun tryClick(candidate: AccessibilityNodeInfo): Boolean {
            val actions = accessibilityActionNames(candidate)
            if (!AccessibilityRoles.isStrongActivatable(candidate.isClickable, actions)) return false
            if (candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            if (candidate.performAction(AccessibilityNodeInfo.ACTION_SELECT)) return true
            return false
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (tryClick(child)) return true
            for (j in 0 until child.childCount) {
                val grand = child.getChild(j) ?: continue
                if (tryClick(grand)) return true
            }
        }
        val parent = node.parent ?: return false
        for (i in 0 until parent.childCount) {
            val sib = parent.getChild(i) ?: continue
            if (sib === node) continue
            if (tryClick(sib)) return true
        }
        return false
    }

    private fun clickActivatableAncestor(node: AccessibilityNodeInfo): Boolean {
        var parent = node.parent
        repeat(6) {
            if (parent == null) return false
            val actions = accessibilityActionNames(parent!!)
            if (AccessibilityRoles.isActivatable(parent!!.isClickable, actions)) {
                if (parent!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                if (parent!!.performAction(AccessibilityNodeInfo.ACTION_SELECT)) return true
            }
            parent = parent!!.parent
        }
        return false
    }

    private fun includeSiblingApplicationWindows(nodes: MutableList<UiNodeSnapshot>, consumedWindows: MutableSet<Int>, hostPackage: String, past: Past? = null) {
        // GATE is added separately as bounded synthetic state, never as the animated Compose tree.
        for (window in windowsOnAllDisplays.get(0).orEmpty()) {
            val wroot = window.root ?: continue
            if (wroot.windowId in consumedWindows) continue
            val pkg = wroot.packageName?.toString().orEmpty()
            val isWeb = isWebishWindow(window, wroot)
            if (!TaskSurfaceWindows.includeSibling(window.type, pkg, hostPackage)) continue
            if (!OverlayChromeObservation.shouldCollectSiblingWindow(window.type, pkg, isWeb)) continue
            collectNode(wroot, "w${window.id}/0", null, 0, nodes, past = past)
            consumedWindows += wroot.windowId
        }
    }

    private fun isWebishWindow(window: AccessibilityWindowInfo, root: AccessibilityNodeInfo): Boolean {
        val pkg = root.packageName?.toString().orEmpty().lowercase()
        val title = window.title?.toString().orEmpty().lowercase()
        val cls = root.className?.toString().orEmpty().lowercase()
        return "chrome" in pkg || "webview" in pkg || "browser" in pkg ||
            "chrome" in title || "webview" in cls || "web_view" in cls
    }

    // The foreground task's package from the last structural event, and the window layout it was read for.
    @Volatile private var rememberedHostPackage: String? = null
    private var rememberedHostWindows: List<Int> = emptyList()
    private var rememberedHostAt = 0L

    private fun hostStale(front: List<AccessibilityWindowInfo>): Boolean =
        front.map { it.id } != rememberedHostWindows || android.os.SystemClock.uptimeMillis() - rememberedHostAt > HOST_TTL_MS

    private fun rememberHost(front: List<AccessibilityWindowInfo>, host: AccessibilityNodeInfo?) {
        rememberedHostPackage = host?.packageName?.toString()
        rememberedHostWindows = front.map { it.id }
        rememberedHostAt = android.os.SystemClock.uptimeMillis()
    }

    private fun preferredForegroundRoot(listed: List<AccessibilityWindowInfo> = windowsOnAllDisplays.get(0).orEmpty()): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        // Each window's root is read once: reading it again could come back null for a dialog (alpha 91).
        val roots = listed.associate { it.id to it.root }
        val ordered = TaskSurfaceWindows.ordered(listed.map { window ->
            TaskSurfaceWindows.Window(window.id, window.type, roots[window.id]?.packageName?.toString().orEmpty(),
                window.layer, window.isActive, window.isFocused, window.isInPictureInPictureMode)
        }, active?.windowId)
        ordered.firstNotNullOfOrNull { roots[it.id] }?.let { return it }
        // OEM fallback only when enumeration is unavailable. Never use Cyclone's untyped overlay root.
        return active?.takeIf { listed.isEmpty() && !it.packageName.isNullOrBlank() && it.packageName?.toString() !in setOf("com.cyclone.mobile", "com.android.systemui") }
    }

    /** Whether this window is still on the screen; only the list of windows is asked. */
    fun stands(windowId: Int): Boolean = runCatching { windowsOnAllDisplays.get(0).orEmpty().any { it.id == windowId } }.getOrDefault(true)

    /** The app in front; null while the window in use can't be read, as with a question of Android's own. */
    fun frontApp(): String? = runCatching {
        val used = windowsOnAllDisplays.get(0).orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && (it.isActive || it.isFocused) }
        if (used.any { it.root == null }) null else preferredForegroundRoot()?.packageName?.toString()
    }.getOrNull()

    internal fun foregroundTaskWindowId(): Int? = preferredForegroundRoot()?.windowId

    /**
     * V2.9 replay optimization: a human may demonstrate a two-second hold, but if Android exposes
     * ACTION_LONG_CLICK Cyclone sends that semantic action immediately. The original gesture duration
     * remains only as a compatibility fallback for apps that do not expose a native long-click.
     */
    fun longPress(
        selector: ElementSelector,
        durationMs: Long = 650,
        humanize: HumanizePreference = HumanizePreference.AUTO,
        commandId: String? = null,
    ): Boolean {
        if (!agentCanAct()) return false
        repeat(2) {
            val target = resolveLiveTarget(selector) ?: return@repeat
            val (snapshotNode, node) = target
            if (!sameNode(snapshotNode, node)) return@repeat
            val advertisesLongClick = snapshotNode.actions.contains("ACTION_LONG_CLICK") || node.isLongClickable
            if (advertisesLongClick && node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                DeviceState.addLog("Semantic ACTION_LONG_CLICK used instead of timed hold")
                return true
            }
            return HumanGestureDispatch.longPress(
                service = this,
                x = snapshotNode.bounds.centerX,
                y = snapshotNode.bounds.centerY,
                durationMs = durationMs,
                preference = humanize,
                kind = RuntimeGestureKind.LONG_PRESS,
                commandId = commandId,
                targetBounds = snapshotNode.bounds,
            )
        }
        return false
    }

    /**
     * Driver 9.4: the app gave this field a Search key, so Enter searches here, whatever the app or its language. A Go or
     * Done key says nothing of the kind (a web form has one too), so those keep asking.
     */
    fun enterSearches(selector: ElementSelector): Boolean {
        // A page that is still filling its list of suggestions can move the box between the two looks.
        val (seen, node) = resolveLiveTarget(selector) ?: resolveLiveTarget(selector) ?: return false
        if (!node.isEditable || node.isPassword || !node.isFocused) return false
        if (holdsForWholePage(observe(markFresh = false)) { com.cyclone.mobile.policy.SearchBar.looksUp(it, seen) }) return true
        return com.cyclone.mobile.policy.EnterKey.searches(
            app = node.packageName?.toString() ?: return false,
            told = {
                runCatching { inputMethod }.getOrNull()?.takeIf { it.currentInputStarted }?.currentInputEditorInfo?.let {
                    com.cyclone.mobile.policy.EnterKey.Told(it.packageName, (it.imeOptions and
                        android.view.inputmethod.EditorInfo.IME_MASK_ACTION) == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
                }
            },
            // The cursor must still be in this box when the app answers, not in one that opened in the meantime.
            steppedBack = { hear -> com.cyclone.mobile.ui.overlay.OverlayGesturePassthrough.withHostFocus { hear() && node.refresh() && node.isFocused } },
        )
    }

    /** This control is the arrow or the cross of the one search or address bar on its page. */
    fun pressesSearchBar(selector: ElementSelector): Boolean {
        val snapshot = observe(markFresh = false)
        val node = SelectorEngine.resolve(snapshot, selector, 1).firstOrNull()?.node ?: return false
        return holdsForWholePage(snapshot) { com.cyclone.mobile.policy.SearchBar.owns(it, node) || com.cyclone.mobile.policy.KeyPad.erases(it, node) }
    }

    /**
     * An approval is only left out when the whole page agrees. A quick reading leaves out what was scrolled away, and a form's
     * other fields can be there, so its "this only searches" is asked again of everything the page holds.
     */
    private fun holdsForWholePage(snapshot: UiSnapshot, holds: (List<UiNodeSnapshot>) -> Boolean): Boolean =
        holds(snapshot.nodes) && (snapshot.pastTheEdge == 0 || holds(observe(markFresh = false, whole = true).nodes))

    /** Presses the keyboard action key (Enter, Search, Go) on the grounded editable field. */
    fun imeEnter(selector: ElementSelector): Boolean {
        if (!agentCanAct()) return false
        repeat(2) {
            val target = resolveLiveTarget(selector) ?: return@repeat
            val (snapshotNode, node) = target
            if (!sameNode(snapshotNode, node)) return@repeat
            if (!node.isEditable) return false
            return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return false
    }

    fun typeEditable(
        plan: PhoneTypeEngine.ExecutePlan,
        value: CharSequence,
        redactObservedText: Boolean = false,
    ): PhoneTypeEngine.LiveResult {
        if (!agentCanAct()) {
            return PhoneTypeEngine.LiveResult(
                ok = false,
                error = PhoneToolError(PhoneToolErrorCode.ACTION_FAILED, "Agent cannot act"),
                elementId = plan.elementId,
                rawNodeId = plan.rawNodeId,
            )
        }
        return PhoneTypeEngine.perform(
            plan,
            value,
            AccessibilityTypeLive(displayId = 0, targetPackage = null),
            redactObservedText = redactObservedText,
        )
    }

    /**
     * Workspace-scoped secure input. Authority is proved by PhoneToolExecutor before entry;
     * this method only resolves the exact node on [displayId] and performs ACTION_SET_TEXT.
     */
    internal fun typeEditableOnDisplay(
        plan: PhoneTypeEngine.ExecutePlan,
        value: CharSequence,
        displayId: Int,
        targetPackage: String,
        /** True for secrets (set-text only, exact in-process match); false for ordinary text (the full ladder). */
        redact: Boolean = true,
    ): PhoneTypeEngine.LiveResult {
        if (displayId <= 0 || targetPackage.isBlank()) {
            return PhoneTypeEngine.LiveResult(
                ok = false,
                error = PhoneToolError(PhoneToolErrorCode.INVALID_REQUEST, "Invalid workspace target"),
                elementId = plan.elementId,
                rawNodeId = plan.rawNodeId,
            )
        }
        return PhoneTypeEngine.perform(
            plan,
            value,
            AccessibilityTypeLive(displayId = displayId, targetPackage = targetPackage),
            redactObservedText = redact,
        )
    }

    private inner class AccessibilityTypeLive(
        private val displayId: Int,
        private val targetPackage: String?,
    ) : PhoneTypeEngine.LiveHost {

        override fun resolve(plan: PhoneTypeEngine.ExecutePlan): Any? {
            val node = nodeAtTaskPath(plan.path, displayId, targetPackage) ?: return null
            if (!node.isEditable ||
                (plan.expectedPackageName != null && node.packageName?.toString() != plan.expectedPackageName) ||
                (plan.expectedClassName != null && node.className?.toString() != plan.expectedClassName) ||
                (plan.expectedResourceId != null && node.viewIdResourceName.orEmpty() != plan.expectedResourceId) ||
                (plan.expectedPassword != null && node.isPassword != plan.expectedPassword)) return null
            return AccessibilityTypeHandle(plan.path, node, plan.rawNodeId, plan)
        }

        override fun view(handle: Any, redactText: Boolean): PhoneTypeEngine.LiveView? {
            val target = handle as? AccessibilityTypeHandle ?: return null
            val node = target.node
            val text = node.text
            val textLength = text?.length ?: 0
            return PhoneTypeEngine.LiveView(
                rawNodeId = target.rawNodeId,
                path = target.path,
                editable = node.isEditable,
                focused = node.isFocused,
                enabled = node.isEnabled,
                textLength = textLength,
                textDigest = if (redactText) "<redacted>" else PhoneTypeEngine.digest(text ?: ""),
                actions = accessibilityActionNames(node),
                password = node.isPassword,
            )
        }

        override fun focus(handle: Any): Boolean {
            val target = handle as? AccessibilityTypeHandle ?: return false
            return target.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        }

        override fun click(handle: Any): Boolean {
            val target = handle as? AccessibilityTypeHandle ?: return false
            return target.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        override fun setText(handle: Any, value: CharSequence): Boolean {
            val target = handle as? AccessibilityTypeHandle ?: return false
            if (displayId == 0) {
                val rect = Rect().also { target.node.getBoundsInScreen(it) }
                TraceField.acted(TraceActKind.TYPE, rect.exactCenterX(), rect.exactCenterY())
            }
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            return target.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }

        override fun matchesText(handle: Any, value: CharSequence): Boolean {
            val target = handle as? AccessibilityTypeHandle ?: return false
            val observed = target.node.text ?: return false
            if (observed.length != value.length) return false
            for (index in 0 until value.length) {
                if (observed[index] != value[index]) return false
            }
            return true
        }

        override fun refresh(handle: Any): Any? {
            val target = handle as? AccessibilityTypeHandle ?: return null
            if (target.opened) return target.takeIf { it.node.refresh() && it.node.isEditable }
            target.plan?.let { return resolve(it) }
            val node = nodeAtTaskPath(target.path, displayId, targetPackage) ?: return null
            return if (node.isEditable) AccessibilityTypeHandle(target.path, node, target.rawNodeId) else null
        }

        override fun settle() {
            Thread.sleep(TYPE_SETTLE_MS)
        }

        /**
         * Plan 52: touch the field like a person so the app opens the keyboard itself (focusing it by Accessibility
         * never does). Main screen only; one more touch if the keyboard does not appear, then the ladder goes on.
         */
        override fun raiseKeyboard(handle: Any): Boolean? {
            if (displayId != 0) return null
            val target = handle as? AccessibilityTypeHandle ?: return null
            val node = target.node
            if (node.isPassword) return null
            if (node.isFocused && keyboardOnScreen()) return true
            val rect = Rect().also { node.getBoundsInScreen(it) }
            if (rect.width() < 24 || rect.height() < 16) return null
            // The middle-left of the field: clear of trailing clear/eye icons a finger could press instead.
            val zone = UiBounds(
                rect.left + (rect.width() * 0.2f).toInt(), rect.top + (rect.height() * 0.25f).toInt(),
                rect.left + (rect.width() * 0.6f).toInt(), rect.bottom - (rect.height() * 0.25f).toInt(),
            )
            if (keyboardCovers(zone)) return null
            repeat(2) { attempt ->
                // Driver 9.7: the first touch can have opened another page or box. A second one in the same place then pressed
                // whatever came there: a suggestion under a search bar, and with it an old search.
                if (attempt > 0) {
                    if (opened(handle) != null) return true
                    val still = (refresh(handle) as? AccessibilityTypeHandle)?.node ?: return false
                    if (Rect().also { still.getBoundsInScreen(it) } != rect || still.viewIdResourceName != node.viewIdResourceName) return false
                }
                val tapped = HumanGestureDispatch.tap(
                    service = this@CycloneAccessibilityService,
                    x = zone.centerX,
                    y = zone.centerY,
                    preference = HumanizePreference.LIGHT,
                    kind = RuntimeGestureKind.FALLBACK_TAP,
                    targetBounds = zone,
                    mode = "keyboard_touch",
                )
                if (!tapped) return if (attempt == 0) null else false
                if (waitForKeyboard(KEYBOARD_WAIT_MS)) return true
            }
            return false
        }

        override fun opened(handle: Any): Any? {
            if (displayId != 0) return null
            val touched = (handle as? AccessibilityTypeHandle)?.node ?: return null
            val app = touched.packageName?.toString() ?: return null
            var waited = 0L
            while (waited <= OPENED_WAIT_MS) {
                val box = preferredForegroundRoot()?.takeIf { it.packageName?.toString() == app }
                    ?.let { runCatching { it.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull() }
                if (box == touched) return null
                if (box != null && box.isEditable && box.isEnabled && !box.isPassword) {
                    val about = listOf(box.viewIdResourceName, box.hintText, box.contentDescription).joinToString(" ") { it?.toString().orEmpty() }
                    val editor = runCatching { inputMethod }.getOrNull()?.takeIf { it.currentInputStarted }?.currentInputEditorInfo
                    if (PhoneTypeEngine.sensitiveWords(about) || editor != null && secretEditor(editor.inputType)) return null
                    // The cursor is there and the app takes text from a keyboard: this is the box that opened.
                    if (editor?.packageName == app) return AccessibilityTypeHandle("opened", box, "opened", opened = true)
                }
                Thread.sleep(50L)
                waited += 50L
            }
            return null
        }

        /**
         * Plan 52: key-by-key typing through the Accessibility input method (Android 13+), with the owner's own
         * keyboard on screen. Only into the field Cyclone touched (same app, focused, not a password editor), and
         * only while the agent may act. The value never leaves this process; nothing about the keys is recorded.
         */
        override fun typeKeys(
            handle: Any,
            strokes: List<com.cyclone.mobile.gesture.typing.Keystroke>,
        ): PhoneTypeEngine.KeysOutcome {
            if (displayId != 0) return PhoneTypeEngine.KeysOutcome.UNAVAILABLE
            val target = handle as? AccessibilityTypeHandle ?: return PhoneTypeEngine.KeysOutcome.UNAVAILABLE
            if (target.node.isPassword) return PhoneTypeEngine.KeysOutcome.UNAVAILABLE
            val method = runCatching { inputMethod }.getOrNull()
            if (method == null) {
                com.cyclone.mobile.gesture.Hands.keystrokesSupported = false
                return PhoneTypeEngine.KeysOutcome.UNAVAILABLE
            }
            val expectedPackage = target.node.packageName?.toString()
            fun connection(): android.accessibilityservice.InputMethod.AccessibilityInputConnection? {
                if (!method.currentInputStarted) return null
                val info = method.currentInputEditorInfo ?: return null
                if (expectedPackage != null && info.packageName != expectedPackage) return null
                if (secretEditor(info.inputType)) return null
                return method.currentInputConnection
            }
            var input = connection()
            var waited = 0L
            while (input == null && waited < KEYBOARD_WAIT_MS) {
                Thread.sleep(50L)
                waited += 50L
                input = connection()
            }
            if (input == null) return PhoneTypeEngine.KeysOutcome.UNAVAILABLE
            if (!target.node.refresh() || !target.node.isFocused) return PhoneTypeEngine.KeysOutcome.UNAVAILABLE
            val rect = Rect().also { target.node.getBoundsInScreen(it) }
            TraceField.acted(TraceActKind.TYPE, rect.exactCenterX(), rect.exactCenterY())
            // Replace whatever the field holds, as set-text does: the first key overwrites the selection.
            input.performContextMenuAction(android.R.id.selectAll)
            for (stroke in strokes) {
                Thread.sleep(stroke.delayMs)
                if (!agentCanAct()) return PhoneTypeEngine.KeysOutcome.STOPPED
                val live = connection() ?: return PhoneTypeEngine.KeysOutcome.UNAVAILABLE
                if (stroke.backspace) {
                    live.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL))
                    live.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DEL))
                } else {
                    live.commitText(stroke.text!!, 1, null)
                }
            }
            return PhoneTypeEngine.KeysOutcome.DONE
        }

        override fun readText(handle: Any): CharSequence? {
            val target = handle as? AccessibilityTypeHandle ?: return null
            if (target.node.isPassword) return null
            return if (target.node.isShowingHintText) "" else target.node.text ?: ""
        }

        /**
         * Plan 21 (Hands): clipboard + ACTION_PASTE over the field's whole text. The clip is marked sensitive (no
         * preview), and afterwards the owner's previous clip is put back, or ours is cleared. Never for passwords.
         */
        override fun paste(handle: Any, value: CharSequence): Boolean {
            val target = handle as? AccessibilityTypeHandle ?: return false
            val node = target.node
            if (node.isPassword) return false
            val clipboard = getSystemService(android.content.ClipboardManager::class.java) ?: return false
            val previous = runCatching { clipboard.primaryClip }.getOrNull()
            val clip = android.content.ClipData.newPlainText("Cyclone", value).apply {
                description.extras = android.os.PersistableBundle().apply {
                    putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            return try {
                clipboard.setPrimaryClip(clip)
                if (!node.isFocused) node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val length = if (node.isShowingHintText) 0 else node.text?.length ?: 0
                if (length > 0) {
                    node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, length)
                    })
                }
                if (displayId == 0) {
                    val rect = Rect().also { node.getBoundsInScreen(it) }
                    TraceField.acted(TraceActKind.TYPE, rect.exactCenterX(), rect.exactCenterY())
                }
                node.performAction(AccessibilityNodeInfo.ACTION_PASTE).also {
                    // Give the app a moment to read the clip before it is replaced.
                    Thread.sleep(PASTE_SETTLE_MS)
                }
            } catch (_: Exception) {
                false
            } finally {
                runCatching { if (previous != null) clipboard.setPrimaryClip(previous) else clipboard.clearPrimaryClip() }
            }
        }
    }

    /** Plan 52: the owner's keyboard (an input-method window) is on screen. */
    fun keyboardOnScreen(): Boolean = runCatching {
        windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    }.getOrDefault(false)

    /** Plan 52: the keyboard covers any part of [bounds]; a finger there would press a key, not the target. */
    fun keyboardCovers(bounds: UiBounds): Boolean = runCatching {
        windows.any { window ->
            window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD &&
                Rect().also { window.getBoundsInScreen(it) }.intersects(bounds.left, bounds.top, bounds.right, bounds.bottom)
        }
    }.getOrDefault(false)

    private fun waitForKeyboard(timeoutMs: Long): Boolean {
        var waited = 0L
        while (waited <= timeoutMs) {
            if (keyboardOnScreen()) return true
            Thread.sleep(50L)
            waited += 50L
        }
        return false
    }

    private fun secretEditor(inputType: Int): Boolean {
        val klass = inputType and android.text.InputType.TYPE_MASK_CLASS
        val variation = inputType and android.text.InputType.TYPE_MASK_VARIATION
        return (klass == android.text.InputType.TYPE_CLASS_TEXT && variation in setOf(
            android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,
            android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )) || (klass == android.text.InputType.TYPE_CLASS_NUMBER && variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    fun scroll(selector: ElementSelector?, forward: Boolean = true): Boolean {
        if (!agentCanAct()) return false
        val node = if (selector != null) resolveLiveTarget(selector)?.second else findScrollable(preferredForegroundRoot())
        node ?: return false
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val rect = Rect().also { node.getBoundsInScreen(it) }
        TraceField.acted(TraceActKind.SCROLL, rect.exactCenterX(), rect.exactCenterY(), 0f, if (forward) -1f else 1f)
        return node.performAction(action)
    }

    /**
     * Words of a web page that are past the edge: the browser itself brings them into sight, however far away. A heading goes
     * before a line that only mentions them. False when the page doesn't hold them; it was then read to its end, or for as
     * long as a person would wait.
     */
    fun bringIntoSight(words: String): Boolean {
        if (!agentCanAct()) return false
        val wanted = words.trim().lowercase().replace(Regex("\\s+"), " ").ifBlank { return false }
        var until = android.os.SystemClock.uptimeMillis() + SEEK_MS
        var best: AccessibilityNodeInfo? = null
        var worth = 0
        fun over() = worth == PastTheEdge.EXACT || android.os.SystemClock.uptimeMillis() > until
        fun look(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40 || over()) return
            val said = if (node.isEditable || node.isPassword) "" else (node.text ?: node.contentDescription)?.toString().orEmpty().trim().lowercase()
            if (said.isNotEmpty()) {
                val about = node.extras
                val role = about?.getCharSequence(PastTheEdge.ROLE)?.toString()
                val fits = PastTheEdge.worth(said, role, wanted)
                if (fits > worth && about != null) {
                    val at = Rect().also { node.getBoundsInScreen(it) }.let { UiBounds(it.left, it.top, it.right, it.bottom) }
                    if (PastTheEdge.gone(at, PastTheEdge.real(at) { key -> if (about.containsKey(key)) about.getInt(key) else null })) {
                        worth = fits; best = node
                        // A heading that nearly says it is good; one that says just that may follow, but isn't waited for long.
                        if (fits == PastTheEdge.HEADING) until = minOf(until, android.os.SystemClock.uptimeMillis() + BETTER_MS)
                    }
                }
                // Its own words are all there is to it.
                if (PastTheEdge.words(role)) return
            }
            for (i in 0 until node.childCount) {
                if (over()) return
                node.getChild(i)?.let { look(it, depth + 1) }
            }
        }
        preferredForegroundRoot()?.let { look(it, 0) }
        return best?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id) == true
    }

    fun tap(
        x: Float,
        y: Float,
        humanize: HumanizePreference = HumanizePreference.AUTO,
        commandId: String? = null,
    ): Boolean {
        if (!agentCanAct()) return false
        TraceField.acted(TraceActKind.TAP, x, y)
        return HumanGestureDispatch.tap(
            service = this,
            x = x,
            y = y,
            preference = humanize,
            kind = RuntimeGestureKind.COORDINATE_TAP,
            commandId = commandId,
        )
    }

    /**
     * Coordinate tap for what accessibility does not expose, with the same GATE check a labelled click gets:
     * whatever sits under the point is classified before anything is dispatched.
     */
    fun tapPoint(x: Float, y: Float, humanize: HumanizePreference = HumanizePreference.AUTO, commandId: String? = null, holdMs: Long = 0L): Boolean {
        if (!agentCanAct()) return false
        guardPoint("phone.tap_point", x, y)
        // A hold goes through the same check: what a held press opens is chosen after it, by a tap with a check of its own.
        return if (holdMs > 0) longPress(x, y, holdMs, humanize, commandId) else tap(x, y, humanize, commandId)
    }

    /**
     * GATE check for a gesture by position: whatever sits under ([x], [y]) is classified exactly like a labelled
     * click. Throws [GateBlockedException] (and raises the approval card) when the owner must approve first.
     */
    fun guardPoint(action: String, x: Float, y: Float) =
        guardPointFromCurrentCapture(action, x, y, observe(markFresh = false))

    /** Reuse one authoritative same-window semantic snapshot; caller rechecks its revision before dispatch. */
    internal fun guardPointFromCurrentCapture(action: String, x: Float, y: Float, snapshot: UiSnapshot) {
        val labels = ClickGateIntercept.labelsAtPoint(snapshot.nodes, x.toInt(), y.toInt(), snapshot.windows)
        val touched = ClickGateIntercept.touchAt(snapshot.nodes, x.toInt(), y.toInt(), snapshot.windows)?.control
        val decision = ClickGateIntercept.decide(action, labels, OverlayChromeRuntime.snapshot().state,
            onlySearches = touched != null && holdsForWholePage(snapshot) { com.cyclone.mobile.policy.SearchBar.owns(it, touched) ||
                com.cyclone.mobile.policy.KeyPad.erases(it, touched) })
        if (!decision.performClick) {
            if (decision.enterGate && decision.gateClass != null) OverlayChromeRuntime.enterGate(decision.gateClass)
            throw GateBlockedException(decision.gateClass)
        }
    }

    fun longPress(
        x: Float,
        y: Float,
        durationMs: Long = 650,
        humanize: HumanizePreference = HumanizePreference.AUTO,
        commandId: String? = null,
    ): Boolean {
        if (!agentCanAct()) return false
        TraceField.acted(TraceActKind.LONG_PRESS, x, y)
        return HumanGestureDispatch.longPress(
            service = this,
            x = x,
            y = y,
            durationMs = durationMs,
            preference = humanize,
            kind = RuntimeGestureKind.LONG_PRESS,
            commandId = commandId,
        )
    }

    fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 350,
        humanize: HumanizePreference = HumanizePreference.AUTO,
        commandId: String? = null,
        ending: com.cyclone.mobile.gesture.StrokeEnding? = null,
        kind: RuntimeGestureKind = RuntimeGestureKind.SWIPE,
        shape: com.cyclone.mobile.gesture.StrokeShape? = null,
        lift: Double? = null,
    ): Boolean {
        if (!agentCanAct()) return false
        TraceField.acted(TraceActKind.SCROLL, (x1 + x2) / 2f, (y1 + y2) / 2f, x2 - x1, y2 - y1)
        return HumanGestureDispatch.swipe(
            service = this,
            x1 = x1,
            y1 = y1,
            x2 = x2,
            y2 = y2,
            durationMs = durationMs,
            preference = humanize,
            kind = kind,
            commandId = commandId,
            ending = ending,
            shape = shape,
            lift = lift,
        )
    }

    /**
     * Plan 52 run 6: double tap, drag, pinch or draw on the main screen. The phone plans the gesture on the current
     * screen, the approval check judges the controls it touches (a drop on Trash is a delete, a signature is consent)
     * before anything moves, and the gesture is played with the owner's Hands.
     */
    fun handGesture(tool: String, params: org.json.JSONObject, commandId: String?): Boolean {
        if (!agentCanAct()) return false
        if (tool == com.cyclone.mobile.gesture.HandGestureRequest.DRAW_PATH) {
            val refused = when {
                getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked != false -> "the phone is locked."
                com.cyclone.mobile.secrets.SecretsCardRuntime.state.value?.visible == true -> "the owner's private card is open."
                else -> null
            }
            if (refused != null) throw PhoneToolException(PhoneToolError(PhoneToolErrorCode.CAPABILITY_UNAVAILABLE, "Not drawn: $refused", plain = true))
        }
        val snapshot = observe(markFresh = false)
        val metrics = resources.displayMetrics
        val viewport = com.cyclone.mobile.gesture.GestureBounds(0f, 0f, metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
        val seed = com.cyclone.mobile.gesture.HumanGestureSeed.derive(commandId, tool, System.nanoTime())
        // humanize=off asks for exact, centred geometry: Precise hands for this one gesture.
        val style = if (params.optString("humanize").equals("off", ignoreCase = true)) com.cyclone.mobile.gesture.HandsStyle.PRECISE
            else com.cyclone.mobile.gesture.Hands.style
        val plan = HandGestureTools.plan(
            tool, params, snapshot, viewport, style, com.cyclone.mobile.gesture.Hands.handedness,
            com.cyclone.mobile.gesture.SeededGestureRng(seed),
            appLabel = appLabel(snapshot.packageName),
        )
        val prepared = when (plan) {
            is HandGestureTools.Plan.Refused -> throw PhoneToolException(PhoneToolError(plan.code, plan.message, plain = true))
            is HandGestureTools.Plan.Ready -> plan.prepared
        }
        val decision = ClickGateIntercept.decide(tool, prepared.gateLabels, OverlayChromeRuntime.snapshot().state)
        if (!decision.performClick) {
            if (decision.enterGate && decision.gateClass != null) OverlayChromeRuntime.enterGate(decision.gateClass)
            throw GateBlockedException(decision.gateClass)
        }
        TraceField.acted(TraceActKind.TAP, prepared.firstTouch.x, prepared.firstTouch.y)
        return HumanGestureDispatch.gesture(this, prepared.gesture, commandId)
    }

    /** The name under the app's icon; a bank is easier to know by that than by its package. */
    internal fun appLabel(packageName: String?): String? = packageName?.let {
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)).toString() }.getOrNull()
    }

    fun goBack(): Boolean = agentCanAct() && performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = agentCanAct() && performGlobalAction(GLOBAL_ACTION_HOME)

    /** Guided gestures are direct user instructions and bypass the AGENT lock. */
    fun guidedTap(x: Float, y: Float): Boolean = HumanGestureDispatch.tap(
        service = this,
        x = x,
        y = y,
        preference = HumanizePreference.AUTO,
        kind = RuntimeGestureKind.GUIDED_TAP,
    )
    fun guidedLongPress(x: Float, y: Float, durationMs: Long = 750): Boolean = HumanGestureDispatch.longPress(
        service = this,
        x = x,
        y = y,
        durationMs = durationMs,
        preference = HumanizePreference.AUTO,
        kind = RuntimeGestureKind.GUIDED_LONG_PRESS,
    )
    fun guidedSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 350): Boolean = HumanGestureDispatch.swipe(
        service = this,
        x1 = x1,
        y1 = y1,
        x2 = x2,
        y2 = y2,
        durationMs = durationMs,
        preference = HumanizePreference.AUTO,
        kind = RuntimeGestureKind.GUIDED_SWIPE,
    )
    fun guidedBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun guidedHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    private fun rawTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 80)).build()
        return dispatchGesture(gesture, null, null)
    }

    private fun rawLongPress(x: Float, y: Float, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(450, 3000))).build()
        return dispatchGesture(gesture, null, null)
    }

    private fun rawSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(100, 3000))).build()
        return dispatchGesture(gesture, null, null)
    }

    fun takeScreenshot(crop: UiBounds? = null, callback: (Result<ScreenshotArtifact>) -> Unit) = takeScreenshot(crop, false, callback)

    /** [quick]: a JPEG for a model that waits, see [com.cyclone.mobile.capture.ShotFile]. */
    fun takeScreenshot(crop: UiBounds?, quick: Boolean, callback: (Result<ScreenshotArtifact>) -> Unit) {
        // The Trace Field is a non-secure full-screen layer: hide it before any full-display capture.
        TraceFieldCaptureGate.hold { release ->
            val done: (Result<ScreenshotArtifact>) -> Unit = { result -> release(); callback(result) }
            fun take() = try { takeDisplayScreenshot(crop, quick, release, done) } catch (failure: Throwable) { done(Result.failure(failure)) }
            // Android refuses a second picture within a third of a second, whoever asks. Then the second waits its turn.
            val wait = synchronized(screenshotExecutor) {
                val now = android.os.SystemClock.uptimeMillis()
                val turn = maxOf(now, nextShotAt)
                nextShotAt = turn + SHOT_SPACING_MS
                turn - now
            }
            if (wait <= 0) take() else android.os.Handler(mainLooper).postDelayed(::take, wait)
        }
    }

    private fun takeDisplayScreenshot(crop: UiBounds?, quick: Boolean, framed: () -> Unit, callback: (Result<ScreenshotArtifact>) -> Unit) {
        takeScreenshot(Display.DEFAULT_DISPLAY, screenshotExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val copied = runCatching {
                    try {
                        val wrapped = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB))
                            ?: error("Unable to map screenshot buffer")
                        wrapped.copy(Bitmap.Config.ARGB_8888, false) ?: error("Unable to copy screenshot buffer")
                    } finally { result.hardwareBuffer.close() }
                }
                framed()
                // Writing an exact picture is slow; the next one (a model may be waiting for it) must not queue behind it.
                val write = Runnable { callback(copied.mapCatching { bitmap ->
                        if (crop == null) com.cyclone.mobile.ui.overlay.tracefield.TraceFieldBackdrop.ingest(bitmap)
                        val boundedCrop = crop?.let { bounds ->
                            UiBounds(
                                bounds.left.coerceIn(0, bitmap.width), bounds.top.coerceIn(0, bitmap.height),
                                bounds.right.coerceIn(0, bitmap.width), bounds.bottom.coerceIn(0, bitmap.height),
                            ).takeIf { it.width > 0 && it.height > 0 }
                        }
                        val outputBitmap = boundedCrop?.let { Bitmap.createBitmap(bitmap, it.left, it.top, it.width, it.height) } ?: bitmap
                        val file = File(cacheDir, "cyclone-${System.currentTimeMillis()}.${com.cyclone.mobile.capture.ShotFile.extension(quick)}")
                        com.cyclone.mobile.capture.ShotFile.write(outputBitmap, file, quick, 95)
                        if (quick) cacheDir.listFiles { f -> f.name.startsWith("cyclone-") && f.extension == "jpg" }?.sortedByDescending { it.lastModified() }?.drop(8)?.forEach { it.delete() }
                        DeviceState.lastScreenshotPath = file.absolutePath
                        ScreenshotArtifact(file, outputBitmap.width, outputBitmap.height, boundedCrop, System.currentTimeMillis(), capturedAtMonotonicMs = result.timestamp)
                }) }
                if (quick || runCatching { pictureWriter.execute(write) }.isFailure) write.run()
            }

            override fun onFailure(errorCode: Int) {
                callback(Result.failure(IllegalStateException("Screenshot failed: $errorCode")))
            }
        })
    }

    private fun agentCanAct(): Boolean =
        (DeviceState.controller == DeviceState.Controller.AGENT && !DeviceState.requireFreshObservation) ||
            PhoneToolExecutor.humanDesktopControlActive()

    private fun resolveLiveTarget(selector: ElementSelector): Pair<UiNodeSnapshot, AccessibilityNodeInfo>? {
        val snapshot = observe(markFresh = false)
        val match = SelectorEngine.resolve(snapshot, selector, 1).firstOrNull() ?: return null
        val live = liveNodeAtSnapshotPath(match.node) ?: return null
        return match.node to live
    }

    private fun liveNodeAtSnapshotPath(snapshotNode: UiNodeSnapshot): AccessibilityNodeInfo? =
        nodeAtTaskPath(snapshotNode.path)?.takeIf { sameNode(snapshotNode, it) }

    private fun nodeAtTaskPath(
        path: String,
        displayId: Int = 0,
        targetPackage: String? = null,
    ): AccessibilityNodeInfo? {
        val parsed = TaskSurfaceWindows.parseNodePath(path) ?: return null
        val root = if (displayId == 0) {
            val primary = preferredForegroundRoot() ?: return null
            if (parsed.windowId == null || parsed.windowId == primary.windowId) {
                primary
            } else {
                val window = windowsOnAllDisplays.get(0).orEmpty()
                    .firstOrNull { it.id == parsed.windowId } ?: return null
                val candidate = window.root ?: return null
                if (!TaskSurfaceWindows.includeSibling(
                        window.type,
                        candidate.packageName?.toString().orEmpty(),
                        primary.packageName?.toString().orEmpty(),
                    )
                ) return null
                candidate
            }
        } else {
            val packageName = targetPackage ?: return null
            val windows = windowsOnAllDisplays.get(displayId).orEmpty()
            val window = parsed.windowId?.let { id -> windows.firstOrNull { it.id == id } }
                ?: windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    .sortedByDescending { it.layer }
                    .firstOrNull { it.root?.packageName?.toString() == packageName }
                ?: return null
            val candidate = window.root ?: return null
            if (candidate.packageName?.toString() != packageName) return null
            candidate
        }
        var node = root
        // Android throws, instead of answering null, for a child that is no longer there.
        for (index in parsed.children) node = (if (index < node.childCount) runCatching { node.getChild(index) }.getOrNull() else null) ?: return null
        return node
    }

    private fun sameNode(snapshot: UiNodeSnapshot, node: AccessibilityNodeInfo): Boolean {
        val rect = Rect().also { node.getBoundsInScreen(it) }
        return snapshot.className == node.className?.toString().orEmpty() &&
            snapshot.resourceId == node.viewIdResourceName.orEmpty() &&
            snapshot.bounds == UiBounds(rect.left, rect.top, rect.right, rect.bottom)
    }

    private fun collectNode(node: AccessibilityNodeInfo, path: String, parentId: String?, depth: Int, out: MutableList<UiNodeSnapshot>, parentClassName: String = "",
        known: Pair<UiBounds, String>? = null, past: Past? = null) {
        if (depth > 40 || out.size >= 2500) return
        fun place(of: AccessibilityNodeInfo, at: String): Pair<UiBounds, String> {
            val rect = Rect().also { of.getBoundsInScreen(it) }
            val bounds = UiBounds(rect.left, rect.top, rect.right, rect.bottom)
            return bounds to stableNodeId(at, of, bounds)
        }
        val (bounds, id) = known ?: place(node, path)
        // Driver 9.2: every item is fetched and named once; before, once as somebody's child and once more as itself.
        val children = (0 until node.childCount).mapNotNull { i -> node.getChild(i)?.let { child ->
            val placed = place(child, "$path/$i")
            if (past != null && past.leaves(child, placed.first)) null else Triple("$path/$i", child, placed)
        } }
        val childIds = children.map { it.third.second }
        val password = node.isPassword
        val sensitive = isSensitiveEditable(node)
        val safeText = if (sensitive) "" else node.text?.toString().orEmpty()
        val safeDescription = if (sensitive) "" else node.contentDescription?.toString().orEmpty()
        out += UiNodeSnapshot(
            id = id, path = path, parentId = parentId, childIds = childIds, depth = depth, windowId = node.windowId,
            className = node.className?.toString().orEmpty(),
            role = inferRole(node, parentClassName, safeText, safeDescription),
            text = safeText,
            contentDescription = safeDescription,
            resourceId = node.viewIdResourceName.orEmpty(), bounds = bounds,
            clickable = node.isClickable, longClickable = node.isLongClickable, editable = node.isEditable, scrollable = node.isScrollable,
            enabled = node.isEnabled, selected = node.isSelected, checked = node.isChecked, checkable = node.isCheckable,
            focused = node.isFocused, focusable = node.isFocusable, visibleToUser = node.isVisibleToUser,
            actions = accessibilityActionNames(node),
            password = password,
            range = node.rangeInfo?.takeIf { it.type in 0..2 && it.max > it.min }?.let { "${it.current}/${it.max}" }, // type 3: no value, just busy
            order = node.drawingOrder,
            hint = if (node.isEditable && !sensitive) node.hintText?.toString().orEmpty().take(120) else "",
        )
        val selfClass = node.className?.toString().orEmpty()
        children.forEach { (at, child, placed) -> collectNode(child, at, id, depth + 1, out, selfClass, placed, past) }
    }

    /** What one reading leaves out because it was scrolled away, and how much that was. */
    private class Past {
        var left = 0; private set
        fun leaves(node: AccessibilityNodeInfo, bounds: UiBounds): Boolean {
            if (bounds.width > 0 && bounds.height > 0 || node.isEditable || node.isFocused || node.isScrollable) return false
            val about = node.extras ?: return false
            val real = PastTheEdge.real(bounds) { key -> if (about.containsKey(key)) about.getInt(key) else null }
            if (!PastTheEdge.gone(bounds, real) || !PastTheEdge.closed(about.getCharSequence(PastTheEdge.ROLE)?.toString(), node.childCount)) return false
            left++
            return true
        }
    }

    private fun accessibilityActionNames(node: AccessibilityNodeInfo): List<String> = node.actionList.orEmpty().map { action ->
        when (action.id) {
            AccessibilityNodeInfo.ACTION_CLICK -> "ACTION_CLICK"
            AccessibilityNodeInfo.ACTION_LONG_CLICK -> "ACTION_LONG_CLICK"
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> "ACTION_SCROLL_FORWARD"
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> "ACTION_SCROLL_BACKWARD"
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_TO_POSITION.id -> "ACTION_SCROLL_TO_POSITION"
            AccessibilityNodeInfo.ACTION_SET_TEXT -> "ACTION_SET_TEXT"
            AccessibilityNodeInfo.ACTION_EXPAND -> "ACTION_EXPAND"
            AccessibilityNodeInfo.ACTION_COLLAPSE -> "ACTION_COLLAPSE"
            AccessibilityNodeInfo.ACTION_FOCUS -> "ACTION_FOCUS"
            AccessibilityNodeInfo.ACTION_SELECT -> "ACTION_SELECT"
            else -> action.label?.toString()?.takeIf { it.isNotBlank() } ?: "ACTION_${action.id}"
        }
    }.distinct()

    private fun automationSelector(node: AccessibilityNodeInfo): AutomationSelector = AutomationSelector(
        resourceId = node.viewIdResourceName?.takeIf { it.isNotBlank() },
        text = if (isSensitiveEditable(node)) null else node.text?.toString()?.takeIf { it.isNotBlank() },
        contentDescription = if (isSensitiveEditable(node)) null else node.contentDescription?.toString()?.takeIf { it.isNotBlank() },
        role = inferRole(node, ""),
        className = node.className?.toString()?.takeIf { it.isNotBlank() },
        requireClickable = node.isClickable.takeIf { it },
        requireEditable = node.isEditable.takeIf { it },
        requireScrollable = node.isScrollable.takeIf { it },
    )

    private fun stableNodeId(path: String, node: AccessibilityNodeInfo, bounds: UiBounds): String {
        val raw = listOf(path, node.viewIdResourceName.orEmpty(), node.className?.toString().orEmpty(),
            "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}").joinToString("|")
        return sha256(raw).take(16)
    }

    private fun inferRole(
        node: AccessibilityNodeInfo,
        parentClassName: String,
        safeText: String = if (isSensitiveEditable(node)) "" else node.text?.toString().orEmpty(),
        safeDescription: String = if (isSensitiveEditable(node)) "" else node.contentDescription?.toString().orEmpty(),
    ): String {
        return AccessibilityRoles.inferRole(
            className = node.className?.toString().orEmpty(),
            clickable = node.isClickable,
            editable = node.isEditable,
            checkable = node.isCheckable,
            scrollable = node.isScrollable,
            selected = node.isSelected,
            text = safeText,
            contentDescription = safeDescription,
            resourceId = node.viewIdResourceName.orEmpty(),
            parentClassName = parentClassName,
            actions = accessibilityActionNames(node),
        )
    }

    private fun isSensitiveEditable(node: AccessibilityNodeInfo): Boolean {
        if (node.isPassword) return true
        if (!node.isEditable) return false
        val hints = listOf(
            node.viewIdResourceName.orEmpty(),
            node.contentDescription?.toString().orEmpty(),
            node.hintText?.toString().orEmpty(),
            node.className?.toString().orEmpty(),
        ).joinToString(" ")
        return sensitiveEditableHint.containsMatchIn(hints)
    }

    private fun screenFingerprint(packageName: String?, nodes: List<UiNodeSnapshot>): String {
        val normalized = buildString {
            append(packageName.orEmpty())
            nodes.filter { it.visibleToUser && it.windowId != OverlayChromeObservation.OVERLAY_WINDOW_ID }.take(800).forEach {
                append('|').append(it.resourceId).append('|').append(it.text.take(120)).append('|').append(it.contentDescription.take(120))
                    .append('|').append(it.className).append('|').append(it.bounds.left).append(',').append(it.bounds.top)
                    .append(',').append(it.bounds.right).append(',').append(it.bounds.bottom)
            }
        }
        return sha256(normalized).take(20)
    }

    private fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) findScrollable(node.getChild(i))?.let { return it }
        return null
    }

    /** Waits until no accessibility event has touched [displayId] for [quietMs] (at most [maxWaitMs]). */
    fun waitForRevisionQuiet(displayId: Int, quietMs: Long, maxWaitMs: Long) {
        val counter = observationRevisions.computeIfAbsent(displayId) { java.util.concurrent.atomic.AtomicLong() }
        val started = android.os.SystemClock.uptimeMillis()
        var seen = counter.get()
        var quietSince = started
        while (android.os.SystemClock.uptimeMillis() - started < maxWaitMs) {
            Thread.sleep(20)
            val now = counter.get()
            if (now != seen) {
                seen = now
                quietSince = android.os.SystemClock.uptimeMillis()
            } else if (android.os.SystemClock.uptimeMillis() - quietSince >= quietMs) return
        }
    }

    fun waitForUiQuiet(quietMs: Long = 90L, maxWaitMs: Long = 300L) {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < maxWaitMs) {
            val lastEvent = DeviceState.lastUiEventAtMs
            if (lastEvent == 0L || System.currentTimeMillis() - lastEvent >= quietMs) return
            Thread.sleep(20)
        }
    }

    /**
     * Driver 9.3: a page that is still sliding in says nothing about it, so it counted as quiet: it was read a few pixels
     * beside its place and the next action was refused because "a window moved". A look waits until the window in use has
     * arrived. Bounded, and a window that always stands outside the screen is waited for once.
     */
    fun waitForWindowToArrive(maxWaitMs: Long = 400L) {
        val began = android.os.SystemClock.uptimeMillis()
        while (true) {
            val metrics = resources.displayMetrics
            val away = runCatching {
                com.cyclone.mobile.agent.SemanticCaptureBoundary.stillArriving(windowsOnAllDisplays.get(0).orEmpty().map { window ->
                    val at = Rect().also { window.getBoundsInScreen(it) }
                    UiWindowSnapshot(window.id, "", window.type, window.layer, window.isActive, window.isFocused, UiBounds(at.left, at.top, at.right, at.bottom))
                }, metrics.widthPixels, metrics.heightPixels)
            }.getOrNull()
            if (away == null || away == standsOutside) return standStill(maxWaitMs - (android.os.SystemClock.uptimeMillis() - began))
            if (android.os.SystemClock.uptimeMillis() - began >= maxWaitMs) {
                if (away != com.cyclone.mobile.agent.SemanticCaptureBoundary.NOBODY) standsOutside = away
                return
            }
            Thread.sleep(16)
        }
    }
    @Volatile private var standsOutside: String? = null

    /**
     * Driver 9.7: an app that opens grows into its place, well inside the screen. A look in that moment saw everything beside
     * its place, and the press after it was refused because "a window moved". Only after app windows came, went or moved since
     * the last look: wait until two samples agree.
     */
    private fun standStill(maxWaitMs: Long) {
        fun places() = runCatching { windowsOnAllDisplays.get(0).orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
            .map { w -> val at = Rect().also { w.getBoundsInScreen(it) }; "${w.id}@${at.flattenToString()}" }.sorted().joinToString("|") }.getOrDefault("")
        val end = android.os.SystemClock.uptimeMillis() + maxWaitMs
        var was = places()
        while (was != lastPlaces && android.os.SystemClock.uptimeMillis() < end) {
            Thread.sleep(40)
            val now = places()
            if (now == was) lastPlaces = now
            was = now
        }
    }
    @Volatile private var lastPlaces = ""

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).let { bytes ->
            val out = CharArray(bytes.size * 2)
            bytes.forEachIndexed { i, b -> out[i * 2] = HEX[(b.toInt() shr 4) and 15]; out[i * 2 + 1] = HEX[b.toInt() and 15] }
            String(out)
        }
    private val HEX = "0123456789abcdef".toCharArray()
}
private data class AccessibilityTypeHandle(
    val path: String,
    val node: AccessibilityNodeInfo,
    val rawNodeId: String,
    val plan: PhoneTypeEngine.ExecutePlan? = null,
    /** Found by the cursor after a touch, not by its place on the page. */
    val opened: Boolean = false,
)
