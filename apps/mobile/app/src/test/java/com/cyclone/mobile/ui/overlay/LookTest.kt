package com.cyclone.mobile.ui.overlay

import com.cyclone.mobile.ui.overlay.water.WaterChoice
import com.cyclone.mobile.ui.v32.ask.DeviceClass
import com.cyclone.mobile.ui.v32.ask.GlassQuality
import com.cyclone.mobile.ui.v32.ask.QualityMode
import com.cyclone.mobile.ui.v32.ask.QualityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LookTest {
    private val phone = DeviceClass(lowRam = false, totalRamGb = 12.0, cores = 8, performanceClass = 34)
    private val light = DeviceClass(lowRam = true, totalRamGb = 2.0, cores = 4, performanceClass = 0)
    private fun settle(material: WaterChoice, mode: QualityMode, device: DeviceClass = phone) =
        Look.settle(material, mode, QualityPolicy.resolve(mode, device, 0))

    @Test fun thereAreThreeLooksAndEachShowsAsItself() {
        assertEquals(listOf("Fast", "Medium", "Premium"), Look.entries.map { it.label })
        for (look in Look.entries) {
            assertEquals(look, Look.of(look.material, QualityPolicy.resolve(look.quality, phone, 0)))
            assertNull("a look that was chosen never changes by itself", settle(look.material, look.quality))
            assertNull(settle(look.material, look.quality, light))
        }
    }

    @Test fun everyEarlierCombinationBecomesOneLook() {
        assertEquals(Look.PREMIUM, settle(WaterChoice.WATER, QualityMode.AUTO))
        assertEquals(Look.PREMIUM, settle(WaterChoice.WATER, QualityMode.STANDARD))
        assertEquals(Look.FAST, settle(WaterChoice.WATER, QualityMode.LITE))
        assertEquals(Look.FAST, settle(WaterChoice.WATER, QualityMode.AUTO, light))
        assertEquals(Look.MEDIUM, settle(WaterChoice.GRAPHITE, QualityMode.FULL))
        // Never chosen: the phone decides, and nothing is written down as the owner's choice.
        assertNull(settle(WaterChoice.GRAPHITE, QualityMode.AUTO))
        assertNull(settle(WaterChoice.GRAPHITE, QualityMode.AUTO, light))
        for (material in WaterChoice.entries) for (mode in QualityMode.entries) {
            val look = settle(material, mode) ?: continue
            assertNull("settling twice changes nothing more", settle(look.material, look.quality))
        }
    }

    @Test fun aHeatedPhoneKeepsGlassAsGlassUntilTheLastStep() {
        val one = OverlayEffectsPolicy.adapt(GlassQuality.FULL, auto = false, thermalStatus = 2, powerSave = false)
        assertEquals(GlassQuality.STANDARD, one)
        assertTrue(OverlayEffectsPolicy.profile(one).screenPicture)
        for (file in listOf("GlassWorkingMaterial.kt", "WaterlineSideCard.kt")) {
            val code = listOf("src/main/java", "app/src/main/java").map { File(it, "com/cyclone/mobile/ui/overlay/$file") }.first { it.isFile }.readText()
            assertFalse(file, Regex("LocalGlassQuality\\.current\\s*==\\s*[\\w.]*GlassQuality\\.FULL").containsMatchIn(code))
        }
    }
}
