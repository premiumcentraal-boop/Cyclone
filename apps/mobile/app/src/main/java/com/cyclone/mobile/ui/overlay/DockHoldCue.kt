package com.cyclone.mobile.ui.overlay

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Read-only feedback from the existing press recognizer. Never drives it.
 * A tap does not paint a progress arc. Only the recognizer may arm the red stop square.
 */
@Stable
internal class DockHoldCue {
    var down by mutableLongStateOf(NONE)
        private set
    var fraction by mutableFloatStateOf(0f)
        private set

    val active: Boolean get() = down != NONE

    fun begin(stamp: Long) {
        clear()
        if (stamp >= 0L) down = stamp
    }

    /** Ignore a cancelled job's last frame, even when a new press has already started. */
    fun sample(stamp: Long, now: Long): Boolean {
        if (down != stamp || stamp == NONE) return false
        if (now < stamp || now - stamp >= SidePress.HOLD_MS) {
            clear()
            return false
        }
        val dt = (now - stamp - LEAD_MS).coerceAtLeast(0L)
        fraction = dt.toFloat() / (SidePress.HOLD_MS - LEAD_MS)
        return true
    }

    fun clear() {
        down = NONE
        fraction = 0f
    }

    companion object {
        const val NONE = -1L
        const val LEAD_MS = 165L
    }
}

/** No ticker on an idle button. Recomposition happens at contact boundaries; only draw reads fraction. */
@Composable
internal fun rememberDockHoldCue(identity: Any?, enabled: Boolean): DockHoldCue? {
    if (!enabled || OverlayLite.active || !ValueAnimator.areAnimatorsEnabled()) return null
    val cue = remember(identity) { DockHoldCue() }
    val start = cue.down
    if (start != DockHoldCue.NONE) {
        LaunchedEffect(cue, start) {
            delay((start + DockHoldCue.LEAD_MS - SystemClock.uptimeMillis()).coerceAtLeast(0L))
            while (true) {
                val now = withFrameNanos { SystemClock.uptimeMillis() }
                if (OverlayLite.active || !ValueAnimator.areAnimatorsEnabled()) {
                    if (cue.down == start) cue.clear()
                    break
                }
                if (!cue.sample(start, now)) break
            }
        }
    }
    return cue
}

/** On the inside of the existing Send lens. At full hold the original armed state replaces this. */
internal fun Modifier.holdArc(cue: DockHoldCue?): Modifier {
    if (cue == null) return this
    return drawWithCache {
        val inset = 3.2.dp.toPx()
        val origin = Offset(inset, inset)
        val circle = Size((size.width - 2*inset).coerceAtLeast(0f), (size.height - 2*inset).coerceAtLeast(0f))
        val shade = Stroke(width = 3.8.dp.toPx(), cap = StrokeCap.Round)
        val line = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
        onDrawWithContent {
            drawContent()
            val progress = cue.fraction
            if (progress > 0f) {
                // A short gap before the recognizer's threshold. The arc is never a successful command.
                val angle = 348f * progress
                drawArc(Color(0x9a003aa8), -90f, angle, false, origin, circle, style = shade)
                drawArc(Color(0xffe6f5ff), -90f, angle, false, origin, circle, style = line)
            }
        }
    }
}
