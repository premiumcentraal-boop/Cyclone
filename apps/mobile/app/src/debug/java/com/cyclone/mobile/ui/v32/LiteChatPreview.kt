package com.cyclone.mobile.ui.v32

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import com.cyclone.mobile.ui.v32.ask.AskGlassWorldSurface
import com.cyclone.mobile.ui.v32.ask.GlassQuality

/** Production chat and composer on the actual Lite surface. No user's data, model call, or permissions. */
@Preview(name = "Ask Cyclone · Lite", widthDp = 392, heightDp = 820)
@Composable
private fun LiteChat() {
    val context = LocalContext.current
    CycloneV32Theme(glass = true) {
        AskGlassWorldSurface(aiStage = true, previewQuality = GlassQuality.LITE) {
            V39AiChatPage(context = context, refreshTick = 0, onSettings = {})
        }
    }
}
