package com.cyclone.mobile.ui.overlay

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cyclone.mobile.task.TaskEngines
import com.cyclone.mobile.ui.CycloneIcons
import com.cyclone.mobile.ui.overlay.glass.GlassRoundButton

/**
 * Speaking is how a run is corrected: every overlay of a running task has the same microphone, and what is said goes to
 * that task ([com.cyclone.mobile.voice.VoiceSession.correct]). It shows only where the words can really arrive: a task
 * with a mind, at work, not paused.
 */
internal object RunTalk {
    /** The task a spoken change can go to, or null: classic and instant runs have no plan to change. */
    fun target(taskId: String?, paused: Boolean): String? =
        taskId?.takeIf { !paused && it.startsWith(TaskEngines.MIND_TASK_PREFIX) && it.length > TaskEngines.MIND_TASK_PREFIX.length }

    /** Cyclone's own gesture passing over the button never opens the microphone. */
    fun open(taskId: String): Boolean = !OverlayGesturePassthrough.injectedRecently() && OverlayChromeRuntime.beginCorrection(taskId)

    const val LABEL = "Say a change"
    const val DESCRIPTION = "Talk to Cyclone. Say how this task should change"
}

/** Previews show the microphone without a running phone service. */
internal val LocalRunTalkPreview = staticCompositionLocalOf { false }

@Composable
internal fun rememberRunTalk(taskId: String?, paused: Boolean): (() -> Unit)? {
    if (LocalRunTalkPreview.current) return if (paused) null else ({})
    val target = RunTalk.target(taskId, paused) ?: return null
    if (!OverlayChromeRuntime.isAttached()) return null
    return remember(target) { { RunTalk.open(target); Unit } }
}

/** The microphone itself, in the glass of the overlay it stands on. */
@Composable
internal fun RunTalkButton(onTalk: () -> Unit, modifier: Modifier = Modifier, size: Dp = OverlayStackGeometry.BAR_BUTTON_DP.dp, enabled: Boolean = true) {
    GlassRoundButton(RunTalk.DESCRIPTION, onTalk, modifier, enabled = enabled, size = size) {
        Icon(CycloneIcons.Mic, null, Modifier.size(size * .43f), tint = Color.White)
    }
}
