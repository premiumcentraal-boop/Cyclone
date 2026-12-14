package com.cyclone.mobile.gateway

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.cyclone.mobile.ui.v32.CycloneTheme
import com.cyclone.mobile.ui.v32.ask.AskGlassWorldSurface
import com.cyclone.mobile.ui.v32.ask.GlassQuality

/** The real composable, safe illustrative inputs. Neither a provider call nor a paired PC is needed. */
private const val DEMO_NOW = 10_000L
@Composable private fun Sample51(phase: GatewayViewPhase, lite: Boolean = false) {
    val facts = GatewayFacts51(true, true, true, false, phase == GatewayViewPhase.CONNECTED,
        if (phase == GatewayViewPhase.CONNECTED) 1 else 0,
        if (phase == GatewayViewPhase.REVOKED) "REVOKED" else "UNPAIRED",
        if (phase == GatewayViewPhase.PAIRED || phase == GatewayViewPhase.CONNECTED) 1 else 0, false)
    val review = when (phase) {
        GatewayViewPhase.REVIEW -> GatewayReview51("Studio PC", "246 801", DEMO_NOW + 58_000L)
        GatewayViewPhase.QR_REVIEW -> GatewayReview51("", null, DEMO_NOW + 39_000L, true)
        else -> null
    }
    CycloneTheme(glass = true) {
        AskGlassWorldSurface(aiStage = false, previewQuality = if (lite) GlassQuality.LITE else GlassQuality.FULL) {
            Gateway51Screen(GatewayPresentation51.state(facts, review, phase), review, DEMO_NOW, {}, {}, null, null) {
                if (facts.paired > 0) GatewayFold51("Paired PCs", "${facts.paired} paired", false, {}, {})
                GatewayFold51("Connection settings", "", false, {}, {})
                GatewayFold51("Connection details", "", false, {}, {})
            }
        }
    }
}
@Preview(name="5.1 · Connection request", widthDp=392, heightDp=820)
@Composable private fun Review51() = Sample51(GatewayViewPhase.REVIEW)
@Preview(name="5.1 · Lite, small phone, 160% type", widthDp=320, heightDp=690, fontScale=1.6f)
@Composable private fun SmallLite51() = Sample51(GatewayViewPhase.REVIEW, true)
@Preview(name="5.1 · Paired, offline", widthDp=392, heightDp=820)
@Composable private fun Paired51() = Sample51(GatewayViewPhase.PAIRED)
@Preview(name="5.1 · Connected", widthDp=392, heightDp=820)
@Composable private fun Connected51() = Sample51(GatewayViewPhase.CONNECTED)
@Preview(name="5.1 · Fallback QR", widthDp=392, heightDp=820)
@Composable private fun Qr51() = Sample51(GatewayViewPhase.QR_REVIEW)
@Preview(name="5.1 · Expired", widthDp=392, heightDp=820)
@Composable private fun Expired51() = Sample51(GatewayViewPhase.EXPIRED, true)
