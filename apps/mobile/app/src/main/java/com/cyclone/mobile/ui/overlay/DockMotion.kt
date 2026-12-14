package com.cyclone.mobile.ui.overlay

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.runtime.*
import com.cyclone.mobile.capture.LiveCaptureSessionManager
import com.cyclone.mobile.capture.ScreenSharePhase
import com.cyclone.mobile.secrets.SecretsCardRuntime
import com.cyclone.mobile.ui.overlay.cy.POCKET_MS
import com.cyclone.mobile.ui.overlay.cy.PocketClaims
import com.cyclone.mobile.ui.overlay.cy.PocketRead
import com.cyclone.mobile.ui.overlay.cy.PocketTicket
import com.cyclone.mobile.ui.overlay.cy.PocketWitness
import com.cyclone.mobile.ui.overlay.tracefield.TraceFieldCaptureGate
import com.cyclone.mobile.ui.overlay.water.WaterRoute

/** Separate claims for the card's material. No new host, trace, screen sample, sensor or gesture. */
private val cardClaims = PocketClaims()

internal object DockMotion {
    /** The caller supplies the same access/visibility state as the actual controls. */
    fun canStart(
        route: WaterRoute, lensReady: Boolean, cy: Boolean, enabled: Boolean, still: Boolean,
        holding: Boolean, paused: Boolean, voiceQuiet: Boolean,
    ): Boolean = route == WaterRoute.OWNED && lensReady && cy && enabled &&
        !still && !holding && !paused && voiceQuiet

    /** One small nod, with a much smaller return. The wave's centre never leaves the card. */
    fun dip(phase: Float): Float {
        if (!(phase > 0f && phase < 1f)) return 0f
        val t = if (phase < .44f) phase / .44f else (phase - .44f) / .56f
        val arc = 4f * t * (1f - t)
        return arc * arc * if (phase < .44f) 1f else -.28f
    }
}

/**
 * A verification tick is not an invitation to animate a guessed tap position. The wave starts at Cy,
 * inside the existing working surface, after ACTIVE → explicitly verified DONE on the same lane.
 * Reopening, changing lanes, pausing, a capture epoch change or a missed window cannot replay it.
 */
@Composable
internal fun rememberDockWave(
    read: PocketRead?,
    identity: Any?,
    epoch: Long,
    eligible: Boolean,
): (() -> Float)? {
    if (!eligible || read == null || !ValueAnimator.areAnimatorsEnabled()) return null
    val witness = remember(identity, read.lane, epoch) { PocketWitness(cardClaims) }
    var ticket by remember(witness) { mutableStateOf<PocketTicket?>(null) }
    SideEffect {
        val now = SystemClock.elapsedRealtime()
        if (witness.observe(read, true, epoch, now)) ticket = PocketTicket(now, epoch, read.lane)
    }
    val event = ticket ?: return null
    val phase = remember(event) { mutableFloatStateOf(-1f) }

    fun permitted(now: Long): Boolean {
        val fence = TraceFieldCaptureGate.exclusion.value
        return event.permits(now, fence.epoch, read.lane,
            !fence.held && !OverlayLite.active && ValueAnimator.areAnimatorsEnabled() &&
                LiveCaptureSessionManager.state.value.phase == ScreenSharePhase.OFF &&
                SecretsCardRuntime.state.value?.visible != true && !OverlayExternalInteraction.active.value &&
                OverlayChromeRuntime.activity.value != OverlayChromeState.GATE)
    }

    LaunchedEffect(event) {
        try {
            while (true) {
                val now = withFrameNanos { SystemClock.elapsedRealtime() }
                if (!permitted(now)) break
                phase.floatValue = (now - event.ms).toFloat() / POCKET_MS
            }
        } finally {
            event.discard()
            if (ticket === event) ticket = null
        }
    }
    // A draw-only read: the task tree, its controls and the projection never recompose at frame rate.
    return remember(event) { { if (permitted(SystemClock.elapsedRealtime())) phase.floatValue else -1f } }
}
