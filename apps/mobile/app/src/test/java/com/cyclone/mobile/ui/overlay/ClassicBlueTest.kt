package com.cyclone.mobile.ui.overlay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.cyclone.mobile.ui.overlay.glass.BLOOM_PEAK
import com.cyclone.mobile.ui.overlay.glass.GlassBlur
import com.cyclone.mobile.ui.overlay.glass.GlassPalette
import java.io.File
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.pow
import org.junit.Assert.*
import org.junit.Test

/** The Classic overlay's blue redesign: Cyclone blue glass, no teal, and live voice's tide. */
class ClassicBlueTest {
    private fun root(): File = sequenceOf(
        File("src/main/java/com/cyclone/mobile"),
        File("apps/mobile/app/src/main/java/com/cyclone/mobile"),
    ).first { it.isDirectory }

    private fun source(path: String) = File(root(), path).readText()

    private fun contrast(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
    }

    /** [top] at [alpha] over [under], blended the way the screen does (sRGB values, source over). */
    private fun over(top: Color, alpha: Float, under: Color) = Color(
        alpha * top.red + (1 - alpha) * under.red,
        alpha * top.green + (1 - alpha) * under.green,
        alpha * top.blue + (1 - alpha) * under.blue,
    )

    /** OKLCH lightness, chroma and hue (degrees): how light, how colourful and which colour, as the eye sees them. */
    private fun oklch(c: Color): Triple<Double, Double, Double> {
        fun lin(v: Float) = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        val r = lin(c.red); val g = lin(c.green); val b = lin(c.blue)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val L = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val A = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val B = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        return Triple(L, hypot(A, B), (Math.toDegrees(atan2(B, A)) + 360) % 360)
    }

    @Test fun cycloneBlueIsBlueAndReadable() {
        val blue = GlassPalette.ASK_COBALT
        listOf(blue.body.first, blue.body.second, blue.body.third).forEach { c ->
            val (l, chroma, hue) = oklch(c)
            // Blue on the app's own blue hue (not violet, never teal), and calm: about as colourful as denim, a third
            // of its lightness. The electric first cut was half (0.52); the old 5.2 navy was a fifth (0.18).
            assertTrue("body $c is the app's blue (hue $hue)", hue in 255.0..268.0)
            assertTrue("body $c is calm blue, not paint (${chroma / l})", chroma / l in 0.24..0.40)
        }
        // Lighter at the top, deeper at the bottom.
        assertTrue(blue.body.first.luminance() > blue.body.second.luminance())
        assertTrue(blue.body.second.luminance() > blue.body.third.luminance())
        // Words on the glass: the rim ink is body text, the sheen secondary text, the accent icons and the chip.
        listOf(blue.body.first, blue.body.second).forEach { body ->
            assertTrue(contrast(blue.rim, body) >= 7f)
            assertTrue(contrast(blue.sheen, body) >= 4.5f)
            assertTrue(contrast(GlassAccent, body) >= 3f)
            assertTrue(contrast(GlassInk, body) >= 7f)
        }
        assertTrue(contrast(GlassAccentInk, GlassAccent) >= 7f)
        assertTrue(blue.bloom.alpha > 0f)
        assertEquals(0f, GlassPalette.VEIL.bloom.alpha)
        assertEquals(0f, GlassPalette.SMOKE.bloom.alpha)
    }

    @Test fun cycloneBlueIsSeeThroughAndStillReadsOverAWhiteApp() {
        val blue = GlassPalette.ASK_COBALT
        // As see-through as the Glass veil (the first cut hid 95% of the app), and still a card.
        assertTrue(blue.bodyAlpha in 0.80f..0.88f)
        assertTrue(blue.bodyAlpha <= GlassPalette.VEIL.bodyAlpha)
        // The bloom is a tint of light, not paint (the first cut peaked at 0.34).
        assertTrue(BLOOM_PEAK in 0.08f..0.20f)
        // The hardest case: a white app behind, blurred, where the glass is lightest. Words must still read.
        val white = Color.White
        listOf(blue.body.first, blue.body.second, blue.body.third).forEach { body ->
            val clear = over(body, blue.bodyAlpha - GlassBlur.VEIL_LIFT, white)
            assertTrue("ink over a white app", contrast(GlassInk, clear) >= 6f)
            assertTrue("rim ink over a white app", contrast(blue.rim, clear) >= 6f)
            assertTrue("secondary text over a white app", contrast(GlassMuted, clear) >= 4.5f)
            assertTrue("the owner's words over a white app", contrast(blue.sheen, clear) >= 4.5f)
            assertTrue("accent over a white app", contrast(GlassAccent, clear) >= 4f)
            // Without blur the app shows sharp, so the glass is a little denser there: body text reads at AAA.
            assertTrue(contrast(GlassInk, over(body, blue.bodyAlpha, white)) >= 9f)
        }
        // Over a white app the glass still reads blue (a cool slate, not grey).
        val (_, chroma, hue) = oklch(over(blue.body.second, blue.bodyAlpha, white))
        assertTrue(chroma > 0.045 && hue in 255.0..268.0)
    }

    @Test fun theOverlayHasNoTealLeft() {
        val overlay = File(root(), "ui/overlay")
        val teal = listOf("0xFF83DBD7", "0x83DBD7", "0xFF83E6DE", "0xFFA0E2DE", "GlassTeal", "GlassPalette.TEAL",
            "0xFFE0F5F3", "0xFFA6CCCA", "0xFF052528", "0xF2F2FFFD", "0x99BEF5F0", "0xFF8FF3E8", "0xFF3CC4B8")
        overlay.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            teal.forEach { assertFalse("${file.name} still uses $it", text.contains(it)) }
        }
        // The accent the overlay used as teal is blue now.
        assertTrue(GlassAccent.blue > GlassAccent.red && GlassAccent.blue > GlassAccent.green)
    }

    @Test fun classicCardsTakeTheBlueOnlyOverOtherApps() {
        val stack = source("ui/overlay/OverlayGlassStack.kt")
        val host = stack.substringAfter("internal fun hostGlassPalette()").substringBefore("/** Plan 27 geometry")
        // The app's own hosts (smoked glass) keep theirs, and Glass keeps the neutral veil.
        assertTrue(host.contains("host == com.cyclone.mobile.ui.overlay.glass.GlassPalette.VEIL && !waterSelected()"))
        assertTrue(source("ui/overlay/OverlayAppleLiquidComposer.kt").contains("palette = hostGlassPalette()"))
        // The run card over other apps (Classic SideCard) is blue too, not the old near-black veil.
        val side = source("ui/overlay/WaterlineSideCard.kt")
        assertTrue(side.contains("tiltGlass(radius,palette=hostGlassPalette(),lift=glass.lift)"))
        assertFalse(side.contains("GlassPalette.VEIL"))
        // The edge shine still follows the tilt, now with Cyclone blue's bloom under the sheen.
        val tilt = source("ui/overlay/glass/TiltGlass.kt")
        assertTrue(tilt.contains("if (palette.bloom.alpha > 0f) drawRect(Brush.radialGradient("))
        assertTrue(tilt.contains("val intensity = GlassOptics.rimIntensity(rim[i + 4], theta, thin)"))
    }

    @Test fun liveVoiceIsTheAskCardWithATide() {
        val live = source("ui/overlay/AiModeOverlay.kt").substringAfter("internal fun AiModePanel")
        // The Ask bar's own size and corners, the Classic shine underneath, the tide over it.
        assertTrue(live.contains("val radius = OverlayStackGeometry.BAR_RADIUS_DP.dp"))
        assertTrue(live.contains(".tiltGlass(radius, dots = !OverlayLite.active, thin = true, palette = palette)"))
        assertTrue(live.contains(".voiceTide(tide, radius, warm = face.warm)"))
        // Every control the old panel had: talk (one button, labelled), Stop, and Not now when Cyclone asks.
        assertTrue(live.contains("onClick = onOrb"))
        assertTrue(live.contains("onClick(label = \"Talk\") { onOrb(); true }"))
        assertTrue(live.contains("onClick = onStop"))
        assertTrue(live.contains("onClick = onNotNow"))
        assertFalse(live.contains("DriveOrb("))
        // The level reaches the card as a lambda: a louder voice redraws it, never recomposes it.
        val panel = source("ui/overlay/AiModeOverlay.kt").substringAfter("private fun PanelContent()").substringBefore("/** The button's touch")
        assertTrue(panel.contains("val level = session.level.collectAsState()"))
        assertTrue(panel.contains("AiModePanel(panelFace, { level.value }"))
    }

    @Test fun classicDictationIsCleanAndFollowsLoudnessOnly() {
        val bar = source("ui/overlay/OverlayAppleLiquidComposer.kt")
        // One listening look: while it listens the bar wears the voice panel, whose bars move with the voice.
        assertTrue(bar.contains("if (voiceListening) ListeningPanel(text, onStopDictation"))
        val panel = source("ui/overlay/ListeningPanel.kt")
        assertTrue(panel.contains("AiModePanel(ListeningWords.face(heard, waiting), { DictationLevel.level.value }"))
        for (page in listOf("ui/v32/CycloneHomeComposer.kt", "ui/v32/CycloneV39AiChatPage.kt")) {
            assertTrue(page, source(page).contains("rememberOwnDictation()"))
            assertFalse(page, source(page).contains("Listening…"))
        }
        assertEquals("Listening…", ListeningWords.face("", "Listening…").cyclone)
        assertEquals("Done", ListeningWords.face("a", "").button)
        val long = (1..40).joinToString(" ") { "word$it" }
        assertTrue(ListeningWords.tail(long).let { it.startsWith("…word") && it.endsWith("word40") && it.length <= ListeningWords.SHOWN + 1 })
        assertTrue(contrast(GlassPalette.ASK_COBALT.body.third, GlassPalette.ASK_COBALT.rim) >= 7f)
        val controller = source("ai/OverlayChromeController.kt")
        assertTrue(controller.contains("if (voiceSession && glassAudio.current(epoch)) com.cyclone.mobile.ui.overlay.DictationLevel.rms(rmsdB)"))
        assertTrue(controller.contains("glassAudio.finish(epoch); com.cyclone.mobile.ui.overlay.DictationLevel.clear()"))
    }

    @Test fun theTideRisesWithAWordAndSettlesSlowly() {
        val up = VoiceTide.follow(0f, 1f, 0.05f)
        val down = 1f - VoiceTide.follow(1f, 0f, 0.05f)
        assertTrue("rises quickly", up > 0.5f)
        assertTrue("falls slowly", down < 0.25f)
        assertTrue(up > down)
        // Converges, clamps and never runs backwards.
        var shown = 0f
        repeat(200) { shown = VoiceTide.follow(shown, 0.6f, 0.016f) }
        assertEquals(0.6f, shown, 0.001f)
        assertEquals(1f, VoiceTide.follow(1f, 4f, 1f), 0.0001f)
        assertEquals(0.3f, VoiceTide.follow(0.3f, 0.9f, 0f), 0.0001f)
    }

    @Test fun theTideStaysInsideTheCard() {
        val band = 200f
        val quiet = VoiceTide.amplitude(band, 0f, 36f)
        val loud = VoiceTide.amplitude(band, 1f, 36f)
        assertTrue(quiet > 0f && loud > quiet)
        assertTrue(loud <= 36f)
        assertEquals(VoiceTide.amplitude(band, 1f, 36f), VoiceTide.amplitude(band, 3f, 36f), 0.0001f)
        assertTrue(VoiceTide.amplitude(66f, 1f, 1000f) < 66f * 0.25f)
    }

    @Test fun loudnessMapsToALevelAndOnlyFollowsSpeech() {
        assertEquals(0f, VoiceTide.fromRmsDb(-10f), 0.0001f)
        assertEquals(0f, VoiceTide.fromRmsDb(Float.NaN), 0.0001f)
        assertEquals(1f, VoiceTide.fromRmsDb(14f), 0.0001f)
        assertTrue(VoiceTide.fromRmsDb(4f) in 0.4f..0.6f)
        assertEquals(0f, VoiceTide.audible(listening = false, speaking = false, level = 0.9f), 0f)
        assertEquals(0.9f, VoiceTide.audible(listening = true, speaking = false, level = 0.9f), 0f)
        assertEquals(1f, VoiceTide.audible(listening = false, speaking = true, level = 2f), 0f)
        DictationLevel.rms(10f)
        assertEquals(1f, DictationLevel.level.value, 0f)
        DictationLevel.clear()
        assertEquals(0f, DictationLevel.level.value, 0f)
    }

    @Test fun waveSpeedsWrapSeamlessly() {
        // Every speed is a whole number of hundredths of a cycle per second, so the 100 s wrap lands on whole cycles.
        val tide = source("ui/overlay/VoiceTide.kt")
        Regex("""turn \* (0\.\d+)f \* t""").findAll(tide).map { it.groupValues[1].toDouble() }.toList().also { speeds ->
            assertEquals(3, speeds.toSet().size)
            speeds.forEach { s -> assertEquals(0.0, (s * VoiceTide.WRAP_S) % 1.0, 1e-6) }
        }
    }
}
