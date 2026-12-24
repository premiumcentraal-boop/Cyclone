package com.cyclone.mobile.ui.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.cyclone.mobile.mind.MindPlanStep
import com.cyclone.mobile.runtime.background.TaskPhase
import com.cyclone.mobile.runtime.background.WorkspaceTaskUi
import com.cyclone.mobile.ui.overlay.glass.TiltGlassTheme
import com.cyclone.mobile.ui.overlay.water.GlassSource
import com.cyclone.mobile.ui.overlay.water.LocalWaterDecor
import com.cyclone.mobile.ui.overlay.water.LocalWaterPreview
import com.cyclone.mobile.ui.overlay.water.ScreenBackdrop
import com.cyclone.mobile.task.TaskCommand
import com.cyclone.mobile.task.TaskEngine
import com.cyclone.mobile.ui.overlay.water.LocalWaterCut
import com.cyclone.mobile.ui.overlay.water.WaterChoice
import com.cyclone.mobile.ui.overlay.water.WaterRoute
import com.cyclone.mobile.ui.overlay.water.WaterDecor
import com.cyclone.mobile.ui.v32.CycloneSignatureTheme
import com.cyclone.mobile.voice.OrbMotion
import com.cyclone.mobile.voice.VoiceFace

/**
 * Debug builds only: every floating surface under each other over one made-up screen, drawn by the production code.
 * It exists to see at a glance that they are one design. Nothing here listens, captures, or starts a task.
 *
 * adb shell am start -n com.cyclone.mobile/.ui.overlay.GlassGalleryActivity --es scene page|photo|dark --es look glass|classic|bare --ei set 1|2
 */
class GlassGalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val bounds = windowManager.currentWindowMetrics.bounds
        val scene = drawScene(intent.getStringExtra("scene") ?: "page", bounds.width(), bounds.height())
        val look = intent.getStringExtra("look") ?: "glass"
        val set = intent.getIntExtra("set", 1)
        OverlayLite.set(intent.getStringExtra("quality") == "lite")
        setContent {
            val decor = remember {
                val pixels = IntArray(scene.width * scene.height).also { scene.getPixels(it, 0, scene.width, 0, 0, scene.width, scene.height) }
                WaterDecor(ScreenBackdrop(GlassSource.Frame(scene.asImageBitmap(), IntOffset.Zero, IntSize(scene.width, scene.height), 1f, 1, 0,
                    GlassSource.Brightness.of(pixels, scene.width, scene.height))), false)
            }
            CycloneSignatureTheme { TiltGlassTheme {
                CompositionLocalProvider(
                    LocalWaterPreview provides if (look == "classic") WaterChoice.GRAPHITE else WaterChoice.WATER,
                    LocalWaterDecor provides decor.takeIf { look == "glass" }) {
                    Box(Modifier.fillMaxSize()) {
                        Image(scene.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (set == 1) FirstSet() else SecondSet()
                        }
                    }
                }
            } }
        }
    }

    @Composable private fun FirstSet() {
        Bar("", false)
        Bar("Find a photo of a hippo", false)
        Bar("", true)
        WhisperCapsule(appPackage = null, ending = null, taskKey = "a", onPause = {}, onStop = {}, onOpenAsk = {})
        AiModePanel(face(OrbMotion.LISTEN, "Listening", "", "Listening…"), { 0.7f }, {}, {}, {})
        AiModePanel(face(OrbMotion.SPEAK, "Speaking", "How high is the Eiffel Tower?", "The Eiffel Tower is 330 metres high."), { 0.4f }, {}, {}, {})
    }

    @Composable private fun SecondSet() {
        val task = WorkspaceTaskUi(taskId = "gallery", app = "Chrome", packageName = "com.android.chrome",
            goal = "Find a photo of a hippo and save it", phase = TaskPhase.WORKING, message = "Looking for a clear photo",
            plannedMilestones = listOf("Open the browser", "Find a clear photo", "Save it"), plannedMilestoneIndex = 1)
        WorkingDockSample()
        OverlayWorkCard(task) {}
        OverlayWorkCard(task, PlanDiversion(2, steered = false, reason = "The first page had no photos.",
            earlier = listOf(MindPlanStep("Open the first result", "done")), dropped = listOf("Open the first result"),
            next = listOf(MindPlanStep("Search for images", "doing")), done = 1)) {}
    }

    @Composable private fun WorkingDockSample() {
        val route = SideRoute("gallery", null, 0, null, null, 1, 0, TaskEngine.MIND, TaskPhase.WORKING, TaskCommand.Pause, false)
        val book = LedgerRead("Find a photo of a hippo and save it", listOf(LedgerRow(LedgerRole.VERIFIED, "Opened the browser"),
            LedgerRow(LedgerRole.CURRENT, "Looking for a clear photo"), LedgerRow(LedgerRole.NEXT, "Save it")))
        val decor = LocalWaterDecor.current
        DockWorkingSurface(book, route, "gallery", true, { true }, true, true, LocalWaterCut.current,
            if (decor != null) WaterRoute.OWNED else WaterRoute.SMOKED, decor, false, {}, { true }, { true }, {}, null, DockVoice.Quiet, talk = {}) {}
    }

    @Composable private fun Bar(text: String, listening: Boolean) = OverlayAppleComposerBar(
        text = text, onTextChanged = {}, focusRequester = remember { FocusRequester() }, onFocusChanged = {},
        placeholder = if (listening) "Listening…" else "Ask Cyclone", menuOpen = false, voiceListening = listening, working = false,
        paused = false, taskKey = "gallery", onPause = {}, onStop = {}, onMenu = {}, onDictate = {}, onPrimary = {}, premiumIdle = true)

    private fun face(motion: OrbMotion, status: String, you: String, line: String) = VoiceFace(motion, status, you, line,
        panel = true, dim = true, warm = false, stop = true, notNow = false, description = "Cyclone voice", stateDescription = status)

    /** A white page with text and a photo, a colourful photo, or a dark app: the three backgrounds glass has to live on. */
    private fun drawScene(kind: String, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); val p = Paint(Paint.ANTI_ALIAS_FLAG); val u = w / 412f
        fun wash(vararg colours: Int) { p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), colours, null, Shader.TileMode.CLAMP)
            c.drawPaint(p); p.shader = null }
        when (kind) {
            "photo" -> {
                wash(0xff0f6d8c.toInt(), 0xffe9a13b.toInt(), 0xffc2386b.toInt(), 0xff2c7a3f.toInt())
                for (i in 0..14) { p.color = if (i % 2 == 0) 0x55ffffff else 0x44102040; c.drawCircle((i * 97 % 412) * u, (i * 173 % 900) * u, (30 + i * 7) * u, p) }
            }
            else -> {
                val dark = kind == "dark"
                c.drawColor(if (dark) 0xff0e1116.toInt() else 0xffffffff.toInt())
                p.textSize = 15 * u
                for (i in 0..44) {
                    p.color = if (dark) 0xffc9d1d9.toInt() else if (i % 6 == 0) 0xff1a56db.toInt() else 0xff202124.toInt()
                    c.drawText("Line ${i + 1}: words of the page below, to see what shines through", 18 * u, (34 + i * 21) * u, p)
                    if (i % 11 == 7) { p.color = 0xffd9482b.toInt(); c.drawRect(230 * u, (i * 21) * u, 400 * u, (i * 21 + 70) * u, p) }
                }
            }
        }
        return out
    }
}
