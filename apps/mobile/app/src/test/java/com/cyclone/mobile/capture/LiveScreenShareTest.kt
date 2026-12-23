package com.cyclone.mobile.capture

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveScreenShareTest {
    @Test fun productShareScreenUsesWholeDisplayAndOverlay() {
        val share = source("ui/v32/CycloneV39AiChatPage.kt")
        val home = source("ui/v32/CycloneHomeComposer.kt")
        val overlay = source("ui/overlay/OverlayChrome.kt")
        val consent = source("capture/LiveCaptureConsentActivity.kt")
        val launcher = source("capture/LiveScreenShare.kt")
        assertFalse(share.contains("LiveScreenShare.start(context)"))
        assertFalse(home.contains("LiveScreenShare.start(context)"))
        val drawer = source("ai/OverlayChromeController.kt").substringAfter("private fun syncToolsSheet(")
            .substringBefore("private fun ")
        assertFalse(drawer.contains("LiveCaptureConsentActivity"))
        assertTrue(overlay.contains("OverlayToolsSheetState"))
        assertTrue(launcher.contains("EXTRA_WHOLE_DISPLAY"))
        assertTrue(launcher.contains("OverlayUserAction.ASK_CYCLONE"))
        assertTrue(launcher.contains("CATEGORY_HOME"))
        assertTrue(consent.contains("createConfigForDefaultDisplay()"))
        assertFalse(consent.contains("if (wholeDisplay && android.os.Build.VERSION.SDK_INT >= 34)"))
        assertTrue(consent.contains("OverlayExternalInteraction.active.value = true"))
        assertFalse(share.contains("MediaProjectionManager"))
    }

    @Test fun sharingPutsNothingOnTheScreenAndLeavesTheLookAlone() {
        val overlay = source("ui/overlay/OverlayChrome.kt")
        val controller = source("ai/OverlayChromeController.kt")
        for (text in listOf(overlay, controller)) {
            assertFalse(text.contains("Sharing screen"))
            assertFalse(text.contains("ScreenSharePill"))
        }
        assertFalse("no window of its own", controller.contains("LiveCaptureSessionManager"))
        assertTrue("the Ask bar keeps its look", overlay.contains("premiumIdle = controlBoundary && !needsYou,"))
        assertFalse(source("ui/overlay/GlassWorkingMaterial.kt").contains("ScreenSharePhase"))
        // The owner can still see that it is on, and stop it.
        val service = source("capture/LiveCaptureService.kt")
        assertTrue(service.contains("startForeground(901") && service.contains("setAction(STOP)"))
        assertTrue("Stop is not hidden in a pile", service.contains(".setGroup(CHANNEL).setVisibility(Notification.VISIBILITY_PUBLIC)"))
        assertTrue(source("gateway/GatewaySettingsActivity.kt").contains("Stop screen sharing"))
    }

    private fun source(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/cyclone/mobile/$relative"),
            File("app/src/main/java/com/cyclone/mobile/$relative"),
            File("apps/mobile/app/src/main/java/com/cyclone/mobile/$relative"),
        )
        return candidates.firstOrNull(File::isFile)?.readText()
            ?: error("Could not locate $relative from ${File(".").absolutePath}")
    }
}
