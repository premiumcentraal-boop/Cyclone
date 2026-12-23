package com.cyclone.mobile.record

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StepClockTest {
    private val lines = mutableListOf<Pair<String, JSONObject>>()
    private var now = 0L
    private val write = StepClock.write
    private val clock = StepClock.now

    @Before fun mine() { StepClock.write = { kind, body -> lines += kind to body }; StepClock.now = { now } }
    @After fun back() { StepClock.write = write; StepClock.now = clock }

    @Test fun aMoveSaysWhereItsTimeWent() {
        StepClock.step("tap") {
            StepClock.time("pause") { now += 200 }
            StepClock.time("look") { now += 50; StepClock.time("read") { now += 300 } }
            StepClock.time("look") { now += 100 }
            StepClock.say("refused", "OCCLUDED")
        }
        val (kind, body) = lines.single()
        assertEquals("step", kind)
        assertEquals("tap", body.getString("name"))
        assertEquals(650, body.getInt("ms"))
        val parts = body.getJSONObject("parts")
        assertEquals(200, parts.getJSONObject("pause").getInt("ms"))
        assertEquals(450, parts.getJSONObject("look").getInt("ms"))
        assertEquals(2, parts.getJSONObject("look").getInt("n"))
        assertEquals(300, parts.getJSONObject("read").getInt("ms"))
        assertEquals("OCCLUDED", body.getString("refused"))
    }

    @Test fun aToolInsideACrewStepCountsForBothAndNeverTwice() {
        StepClock.step("crew") {
            StepClock.time("look") { now += 10 }
            StepClock.step("tap") { StepClock.time("look") { StepClock.time("look") { now += 20 } } }
        }
        assertEquals(listOf("tap", "crew"), lines.map { it.second.getString("name") })
        assertEquals("crew", lines[0].second.getString("inside"))
        assertEquals(20, lines[0].second.getJSONObject("parts").getJSONObject("look").getInt("ms"))
        assertEquals(30, lines[1].second.getJSONObject("parts").getJSONObject("look").getInt("ms"))
    }

    @Test fun aFailingMoveIsStillWrittenAndAFailingLogNeverStopsAMove() {
        runCatching { StepClock.step("tap") { now += 5; error("no") } }
        assertEquals("IllegalStateException", lines.single().second.getString("threw"))
        StepClock.write = { _, _ -> error("the record is full") }
        assertEquals(7, StepClock.step("tap") { 7 })
        StepClock.event("think") { error("bad line") }
        assertEquals("outside a move nothing is timed", 3, StepClock.time("look") { 3 })
    }

    @Test fun onAPrivateScreenOnlyNumbersStay() {
        val body = JSONObject().put("name", "tap").put("ms", 12).put("ok", false).put("why", "Balance 1.234").put("text", "x")
            .put("parts", JSONObject().put("look", JSONObject().put("ms", 4)))
        val kept = RecordPrivacy.numbers(body)
        assertEquals(12, kept.getInt("ms"))
        assertEquals("tap", kept.getString("name"))
        assertEquals(4, kept.getJSONObject("parts").getJSONObject("look").getInt("ms"))
        assertFalse(kept.has("why") || kept.has("text"))
        assertTrue(kept.has("ok"))
    }
}
