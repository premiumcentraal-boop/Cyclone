package com.cyclone.mobile.ui.v32.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AskQualityTest {
    private val flagship = DeviceClass(lowRam = false, totalRamGb = 11.5, cores = 8, performanceClass = 34)
    private val midNoClass = DeviceClass(lowRam = false, totalRamGb = 7.6, cores = 8, performanceClass = 0)
    private val budget = DeviceClass(lowRam = false, totalRamGb = 3.7, cores = 8, performanceClass = 0)
    private val oldMid = DeviceClass(lowRam = false, totalRamGb = 5.6, cores = 8, performanceClass = 0)
    private val goRam = DeviceClass(lowRam = true, totalRamGb = 2.0, cores = 4, performanceClass = 0)

    @Test
    fun autoPicksLiteOnlyForClearlyOlderPhones() {
        assertEquals(GlassQuality.FULL, QualityPolicy.autoTier(flagship))
        assertEquals(GlassQuality.FULL, QualityPolicy.autoTier(midNoClass))
        assertEquals(GlassQuality.LITE, QualityPolicy.autoTier(budget))
        assertEquals(GlassQuality.LITE, QualityPolicy.autoTier(oldMid))
        assertEquals(GlassQuality.LITE, QualityPolicy.autoTier(goRam))
        assertEquals(GlassQuality.LITE, QualityPolicy.autoTier(flagship.copy(cores = 4)))
    }

    @Test
    fun autoPicksPremiumForPixel8ClassPhonesAndStandardInBetween() {
        val pixel8 = DeviceClass(lowRam = false, totalRamGb = 7.5, cores = 9, performanceClass = 34)
        assertEquals(GlassQuality.FULL, QualityPolicy.autoTier(pixel8))
        val mid = DeviceClass(lowRam = false, totalRamGb = 6.5, cores = 8, performanceClass = 0)
        assertEquals(GlassQuality.STANDARD, QualityPolicy.autoTier(mid))
        assertEquals(GlassQuality.STANDARD, QualityPolicy.autoTier(mid.copy(performanceClass = 31)))
        assertEquals(listOf("Premium", "Standard", "Lite"), GlassQuality.entries.map { it.label })
    }

    @Test
    fun theOwnersChoiceWinsAndAutoRemembersAStepDown() {
        assertEquals(GlassQuality.FULL, QualityPolicy.resolve(QualityMode.FULL, budget, steps = 2))
        assertEquals(GlassQuality.STANDARD, QualityPolicy.resolve(QualityMode.STANDARD, budget, steps = 0))
        assertEquals(GlassQuality.LITE, QualityPolicy.resolve(QualityMode.LITE, flagship, steps = 0))
        assertEquals(GlassQuality.FULL, QualityPolicy.resolve(QualityMode.AUTO, flagship, steps = 0))
        // Each step down is one preset; never below Lite.
        assertEquals(GlassQuality.STANDARD, QualityPolicy.resolve(QualityMode.AUTO, flagship, steps = 1))
        assertEquals(GlassQuality.LITE, QualityPolicy.resolve(QualityMode.AUTO, flagship, steps = 2))
        assertEquals(GlassQuality.LITE, QualityPolicy.resolve(QualityMode.AUTO, budget, steps = 1))
    }

    @Test
    fun explanationsSayWhatAutoDid() {
        assertTrue(QualityPolicy.explain(QualityMode.AUTO, GlassQuality.LITE, budget, 0).startsWith("Auto chose Lite"))
        assertEquals("Auto moved to Standard after some slow frames on this phone.",
            QualityPolicy.explain(QualityMode.AUTO, GlassQuality.STANDARD, flagship, 1))
        assertEquals("Auto chose Premium for this phone.", QualityPolicy.explain(QualityMode.AUTO, GlassQuality.FULL, flagship, 0))
        assertEquals("Lite keeps the controls and turns off animated backgrounds.", QualityPolicy.explain(QualityMode.LITE, GlassQuality.LITE, flagship, 0))
    }

    @Test
    fun slowWindowsDowngradeButFastAndTransientBurstsDoNot() {
        fun sample(rows: List<Long>): PassiveFrameSample.Result {
            val monitor = PassiveFrameSample()
            rows.forEach { monitor.record(it * 1_000_000, 16_666_667, false) }
            return monitor.result
        }
        assertEquals(PassiveFrameSample.Result.KEEP, sample(List(120) { 12L }))
        assertEquals(PassiveFrameSample.Result.KEEP, sample(List(120) { if (it < 30) 100L else 12L }))
        assertEquals(PassiveFrameSample.Result.WATCHING, sample(List(59) { 125L }))
        assertEquals(PassiveFrameSample.Result.STEP_DOWN, sample(List(60) { 125L }))
        // Two bad blocks must be consecutive; six late frames in thirty is exactly 20%, not over.
        assertEquals(PassiveFrameSample.Result.KEEP, sample(List(120) { if (it % 30 < 6) 40L else 12L }))
        assertEquals(PassiveFrameSample.Result.STEP_DOWN, sample(List(60) { if (it % 30 < 7) 40L else 12L }))
        assertEquals(PassiveFrameSample.Result.KEEP, sample(List(120) { if (it / 30 % 2 == 0) 40L else 12L }))
    }

    @Test fun noFirstDrawNoInvalidSamplesAndNoPenaltyForHighRefreshOrARealLongerDeadline() {
        val sample = PassiveFrameSample()
        repeat(500) {
            assertEquals(PassiveFrameSample.Result.WATCHING, sample.record(100_000_000, 16_666_667, true))
            assertEquals(PassiveFrameSample.Result.WATCHING, sample.record(-1, 16_666_667, false))
        }
        repeat(120) { sample.record(15_000_000L, 8_333_333, false) }
        assertEquals(PassiveFrameSample.Result.KEEP, sample.result)
        repeat(200) { sample.record(100_000_000L, 16_666_667, false) }
        assertEquals(PassiveFrameSample.Result.KEEP, sample.result)
        val thirtyHz = PassiveFrameSample()
        repeat(120) { thirtyHz.record(32_000_000, 33_333_333, false) }
        assertEquals(PassiveFrameSample.Result.KEEP, thirtyHz.result)
    }

    @Test fun missingCapacityIsLiteAndManualOverrideStaysExplicit() {
        for (unknown in listOf(budget.copy(totalRamGb = Double.NaN), flagship.copy(totalRamGb = 0.0), flagship.copy(cores = 0))) {
            assertEquals(GlassQuality.LITE, QualityPolicy.resolve(QualityMode.AUTO, unknown, steps = 0))
            assertEquals(GlassQuality.FULL, QualityPolicy.resolve(QualityMode.FULL, unknown, steps = 2))
            assertEquals(GlassQuality.STANDARD, QualityPolicy.resolve(QualityMode.STANDARD, unknown, steps = 2))
            assertTrue(QualityPolicy.explain(QualityMode.AUTO, GlassQuality.LITE, unknown, 0).contains("did not report"))
        }
    }

    @Test
    fun rainHoldsWhileScrolling() {
        AskMotion.scrolled(10_000)
        assertTrue(AskMotion.holding(10_200))
        assertFalse(AskMotion.holding(10_000 + AskMotion.RESUME_MS + 1))
    }
}
