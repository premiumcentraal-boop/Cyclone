package com.cyclone.mobile.ui.v32

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import com.cyclone.mobile.ui.v32.ask.AskGlassWorldSurface
import com.cyclone.mobile.ui.v32.ask.GlassQuality

/** Production chat and composer on the actual Lite surface. No user's data, model call, or permissions. */
@Preview(name = "Ask Cyclone · Lite", widthDp = 392, heightDp = 820)
@Composable
private fun LiteChat() {
    val host = LocalContext.current
    // Layoutlib stubs return null for getAll() and for chained editor calls. A clean,
    // already-initialized model catalogue keeps a real chat render read-only and offline.
    val context = remember(host) {
        object : ContextWrapper(host) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val empty = super.getSharedPreferences(name, mode)
                val seed: Map<String, Any> = if (name == "cyclone_openrouter_catalog") {
                    mapOf("selected_models" to emptySet<String>())
                } else {
                    emptyMap()
                }
                return object : SharedPreferences by empty {
                    override fun getAll(): MutableMap<String, *> = seed.toMutableMap()
                    override fun contains(key: String) = key in seed
                }
            }
        }
    }
    CompositionLocalProvider(LocalContext provides context) {
        CycloneV32Theme(glass = true) {
            AskGlassWorldSurface(aiStage = true, previewQuality = GlassQuality.LITE) {
                V39AiChatPage(context = context, refreshTick = 0, onSettings = {})
            }
        }
    }
}
