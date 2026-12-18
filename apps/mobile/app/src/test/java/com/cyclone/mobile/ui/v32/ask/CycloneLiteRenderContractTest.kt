package com.cyclone.mobile.ui.v32.ask

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Guards the real allocation sites; hiding a canvas after allocating a codec/window is not Lite. */
class CycloneLiteRenderContractTest {
    private fun src(path: String): String {
        val file = "src/main/java/com/cyclone/mobile/" + path
        return listOf("", "app/", "apps/mobile/app/").map { File(it + file) }.first(File::exists).readText()
    }
    private fun before(s: String, first: String, second: String) {
        assertTrue("expected '$first' before '$second'", s.indexOf(first) in 0 until s.indexOf(second))
    }

    @Test fun launcherDoesNotRepeatInventoryOrPrewarmLiteShaders() {
        val main = src("MainActivity.kt")
        val create = main.substringAfter("override fun onCreate").substringBefore("override fun onNewIntent")
        before(create, "VisualQuality.load(this)", "GlassQuality.LITE")
        before(create, "GlassQuality.LITE", "TealMatrixShaders.warmAsync()")
        before(create, "initializeCyclone()", "initializedForLauncherResume =")
        assertTrue(create.contains("InstalledAppInventory.snapshot.isNotEmpty()"))
        val resume = main.substringAfter("override fun onResume").substringBefore("override fun onStop")
        val first = resume.substringAfter("if (initializedForLauncherResume)").substringBefore("} else")
        assertFalse(first.contains("initializeCyclone()"))
        assertTrue(first.contains("initializedForLauncherResume = false"))
        assertTrue(first.contains("finalizeStartupWhenReady"))
        assertTrue(resume.substringAfter("} else").contains("initializeCyclone()"))
        assertTrue(main.substringAfter("override fun onNewIntent").substringBefore("setIntent(intent)")
            .contains("initializedForLauncherResume = false"))
    }

    @Test fun resolveBeforeUiEvenIfServiceOrSettingsIsFirst() {
        for (entry in listOf("MainActivity.kt", "ui/overlay/CycloneAiSettingsActivity.kt")) {
            val s = src(entry).substringAfter("override fun onCreate")
            before(s, "VisualQuality.load(this)", "setContent {")
        }
        val trace = src("ui/overlay/tracefield/TraceFieldRuntime.kt")
        before(trace, "quality.load(context)", "attachOnMain(context)")
        val overlay = src("ai/OverlayChromeController.kt").substringAfter("fun show(snapshot:")
        before(overlay, "VisualQuality.load(service)", "ComposeView(service)")
        before(overlay, "if (nativeBlurMount) {", "blurWindows.prepare()")
        before(overlay, "blurWindows.prepare()", "ComposeView(service)")
        assertTrue(overlay.contains("GlassBlur.lite(lite || !nativeBlurMount)"))
        val resolver = src("ui/v32/ask/AskQuality.kt").substringAfter("internal fun resolvedVisualQuality()")
            .substringBefore("object VisualQuality")
        before(resolver, "VisualQuality.load(context)", "VisualQuality.resolved")
        before(resolver, "VisualQuality.resolved", "profile.collectAsState()")
        assertFalse(resolver.contains("LaunchedEffect"))
        val world = src("ui/v32/ask/AskGlassWorld.kt")
        before(world, "previewQuality ?: resolvedVisualQuality()", "if (rich) rememberLayerBackdrop()")
    }

    @Test fun staticIsNotHiddenFull() {
        val world = src("ui/v32/ask/AskGlassWorld.kt")
        assertTrue(world.contains("if (quality == GlassQuality.FULL) rememberInfiniteTransition"))
        assertTrue(world.contains("if (rich && aiStage)"))
        before(world, "backdrop == null ->", "stageVideo != null -> AskVideoField")
        val chat = src("ui/v32/CycloneV39AiChatPage.kt")
        assertTrue(chat.contains("!world && quality != com.cyclone.mobile.ui.v32.ask.GlassQuality.LITE"))
        assertTrue(chat.contains("if (standaloneScene && quality == com.cyclone.mobile.ui.v32.ask.GlassQuality.FULL) rememberInfiniteTransition"))
        before(src("ui/v32/ask/AskRain.kt"), "if (quality == GlassQuality.LITE) return", "AskRain.create(density)")
        before(src("ui/v32/ask/AskBackground.kt").substringAfter("fun AskVideoField"), "GlassQuality.LITE) return", "AndroidView(")
        val trace = src("ui/overlay/tracefield/TraceFieldRuntime.kt")
        before(trace, "profile != com.cyclone.mobile.ui.v32.ask.GlassQuality.LITE", "val field = TraceFieldView")
        assertTrue(trace.contains("else releaseField()"))
        assertTrue(trace.contains("OverlayEffects.tier.collectLatest"))
        val effects = src("ui/overlay/OverlayEffects.kt")
        assertTrue(effects.contains("MutableStateFlow(GlassQuality.LITE)"))
        val standalone = src("ui/v32/ask/AskGlassKit.kt")
        before(standalone, "if (quality == GlassQuality.LITE)", "val backdrop = rememberLayerBackdrop()")
        assertTrue(standalone.contains("if (quality == GlassQuality.FULL) rememberInfiniteTransition"))
        assertTrue(standalone.contains("LocalGlassQuality provides quality"))
        val rain = src("ui/v32/ask/AskRain.kt")
        assertTrue(rain.contains("if (quality == GlassQuality.STANDARD) AskRain.STANDARD_FRAME_NS else AskRain.FRAME_NS"))
        before(src("ui/overlay/tracefield/TraceFieldBackdrop.kt"), "if (!TraceFieldRuntime.isAttached()) return", "screen.copy(")
        assertTrue(src("ui/overlay/glass/GlassBlur.kt").contains("OverlayLite.active) return NoBlur"))
    }

    @Test fun noDecorativeClockForWorkingOrVoiceInLite() {
        val drive = src("ui/overlay/DriverButton.kt")
        assertEquals(2, Regex("""if \(!still\) rememberInfiniteTransition""").findAll(drive).count())
        assertTrue(drive.contains("val voice = levelAnimation?.value ?: levelNow"))
        assertTrue(src("ui/overlay/PlanePill.kt").contains("if (!lite && look == PlanePillLook.SWITCHING) rememberInfiniteTransition"))
        // The voice button has no loop at all now (a solid button while listening); its one fade is instant in Lite.
        val voice = src("ui/overlay/glass/GlassKit.kt").substringAfter("fun VoiceOrbButton(").substringBefore("/** The voice button's soft glass disc")
        assertFalse(voice.contains("rememberInfiniteTransition"))
        assertTrue(voice.contains("tween(if (com.cyclone.mobile.ui.overlay.OverlayLite.active) 0 else VOICE_ON_MS)"))
    }
}
