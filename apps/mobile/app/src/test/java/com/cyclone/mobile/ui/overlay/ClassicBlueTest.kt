package com.cyclone.mobile.ui.overlay

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.cyclone.mobile.ui.overlay.glass.GlassPalette
import java.io.File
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

    @Test fun cycloneBlueIsBlueAndReadable() {
        val blue = GlassPalette.ASK_COBALT
        listOf(blue.body.first, blue.body.second, blue.body.third).forEach { c ->
            assertTrue("body $c leans blue", c.blue > c.red * 2.5f && c.blue > c.green * 2.5f)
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

    @Test fun classicDictationTurnsTheBarBlueWithItsLoudnessOnly() {
        val bar = source("ui/overlay/OverlayAppleLiquidComposer.kt")
        assertTrue(bar.contains("val dictation=if(!selectedGlass && voiceListening)rememberVoiceTide(level={DictationLevel.level.value})else null"))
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
