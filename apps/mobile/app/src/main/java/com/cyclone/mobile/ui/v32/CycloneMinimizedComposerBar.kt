package com.cyclone.mobile.ui.v32

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * First-stage retraction for in-app Ask Cyclone.
 *
 * Unlike the tiny launcher, this remains a real composer: type, add, choose model/intelligence,
 * dictate or send immediately. The up affordance restores the expanded drawer.
 */
@Composable
internal fun CycloneMinimizedComposerBar(
    text: String,
    onTextChanged: (String) -> Unit,
    onExpand: () -> Unit,
    onAdd: () -> Unit,
    onVoice: () -> Unit,
    onSubmit: () -> Unit,
    sendEnabled: Boolean,
    busy: Boolean,
    modifier: Modifier = Modifier,
    voiceActive: Boolean = false,
    heard: String = "",
    onVoiceStop: () -> Unit = {},
) {
    // Plan 27: the folded composer is the same glass Ask bar, with a small open button.
    GlassComposerBar(
        text = text,
        onTextChanged = onTextChanged,
        placeholder = "Ask Cyclone…",
        onAdd = onAdd,
        onVoice = onVoice,
        onVoiceStop = onVoiceStop,
        onSend = onSubmit,
        sendEnabled = sendEnabled,
        busy = busy,
        voiceActive = voiceActive,
        heard = heard,
        modifier = modifier,
        fieldDescription = "Ask Cyclone minimized composer",
        maxLines = 3,
        onExpand = onExpand,
    )
}
