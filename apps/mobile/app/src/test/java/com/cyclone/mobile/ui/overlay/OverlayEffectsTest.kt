package com.cyclone.mobile.ui.overlay

import android.os.PowerManager
import com.cyclone.mobile.ai.OverlayChromeHealth
import com.cyclone.mobile.ui.v32.ask.GlassQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayEffectsTest {
    @Test fun eachPresetKeepsTheLookAndDropsOnlyAlwaysOnWork() {
        val premium = OverlayEffectsPolicy.profile(GlassQuality.FULL)
        assertTrue(premium.crossWindowBlur && premium.screenPicture && premium.tiltLight && premium.fullTraceField && premium.animatedSizes)
        val standard = OverlayEffectsPolicy.profile(GlassQuality.STANDARD)
        assertTrue(standard.crossWindowBlur && standard.screenPicture && standard.animatedSizes)
        assertFalse(standard.tiltLight)
        assertFalse(standard.fullTraceField)
        assertTrue(standard.pictureIntervalMs > premium.pictureIntervalMs)
        val lite = OverlayEffectsPolicy.profile(GlassQuality.LITE)
        assertFalse(lite.crossWindowBlur || lite.screenPicture || lite.tiltLight || lite.fullTraceField || lite.animatedSizes)
    }

    @Test fun heatAndBatterySaverLowerThePresetUntilThePhoneRecovers() {
        val cool = PowerManager.THERMAL_STATUS_NONE
        assertEquals(GlassQuality.FULL, OverlayEffectsPolicy.adapt(GlassQuality.FULL, auto = true, thermalStatus = cool, powerSave = false))
        assertEquals(GlassQuality.STANDARD, OverlayEffectsPolicy.adapt(GlassQuality.FULL, true, PowerManager.THERMAL_STATUS_MODERATE, false))
        assertEquals(GlassQuality.LITE, OverlayEffectsPolicy.adapt(GlassQuality.STANDARD, false, PowerManager.THERMAL_STATUS_MODERATE, false))
        assertEquals(GlassQuality.LITE, OverlayEffectsPolicy.adapt(GlassQuality.FULL, false, PowerManager.THERMAL_STATUS_SEVERE, false))
        // Battery Saver lowers Auto's Premium; an explicit Premium stays.
        assertEquals(GlassQuality.STANDARD, OverlayEffectsPolicy.adapt(GlassQuality.FULL, true, cool, true))
        assertEquals(GlassQuality.FULL, OverlayEffectsPolicy.adapt(GlassQuality.FULL, false, cool, true))
        assertEquals(GlassQuality.LITE, OverlayEffectsPolicy.adapt(GlassQuality.LITE, true, cool, true))
    }

    @Test fun theWatchdogRepairsOnlyALiveOverlayThatLostItsWindow() {
        assertTrue(OverlayChromeHealth.needsRepair(live = true, hasRoot = false, wasOnScreen = false, attached = false, hostStroke = false))
        assertTrue(OverlayChromeHealth.needsRepair(live = true, hasRoot = true, wasOnScreen = true, attached = false, hostStroke = false))
        // A window just added is not attached until its first traversal: left alone.
        assertFalse(OverlayChromeHealth.needsRepair(live = true, hasRoot = true, wasOnScreen = false, attached = false, hostStroke = false))
        assertFalse(OverlayChromeHealth.needsRepair(live = true, hasRoot = true, wasOnScreen = true, attached = true, hostStroke = false))
        assertFalse(OverlayChromeHealth.needsRepair(live = false, hasRoot = false, wasOnScreen = true, attached = false, hostStroke = false))
        assertFalse(OverlayChromeHealth.needsRepair(live = true, hasRoot = false, wasOnScreen = false, attached = false, hostStroke = true))
    }
}
