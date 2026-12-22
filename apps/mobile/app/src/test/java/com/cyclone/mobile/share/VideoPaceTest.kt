package com.cyclone.mobile.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPaceTest {
    /** A network of one queue: a speed and a delay each way. Frames come 60 times a second at the size quality asks for. */
    private class Net(val pace: VideoPace) {
        var now = 0L
        var bps = 50_000_000.0
        var delay = 5L
        private var free = 0.0
        private val answers = ArrayDeque<Pair<Double, Long>>()
        val behind = mutableListOf<Long>()
        var frames = 0

        fun run(ms: Long) {
            val until = now + ms
            behind.clear()
            frames = 0
            while (now < until) {
                now++
                while (answers.isNotEmpty() && answers.first().first <= now) {
                    pace.confirmed(answers.removeFirst().second, now)
                    behind += pace.behindMs
                }
                if (now % 17 == 0L && pace.ready(now)) {
                    val bytes = pace.bitrate / 8 / 60
                    val number = pace.sent(bytes, now, now)
                    free = maxOf(free, now.toDouble()) + bytes * 8_000 / bps
                    answers += (free + 2 * delay) to number
                    frames++
                }
            }
        }
        fun worst() = behind.sorted()[behind.size * 95 / 100]
    }

    @Test
    fun aGoodNetworkGetsFullQuality() {
        val net = Net(VideoPace(12_000_000))
        net.run(12_000)
        assertEquals(12_000_000, net.pace.bitrate)
        net.run(5_000)
        assertTrue("${net.frames} frames", net.frames >= 5 * 55)
        assertTrue("${net.worst()} ms", net.worst() <= 40)
    }

    @Test
    fun aSlowNetworkLosesSharpnessNotTime() {
        val net = Net(VideoPace(12_000_000)).apply { bps = 2_000_000.0; delay = 20 }
        net.run(10_000)
        net.run(20_000)
        assertTrue("${net.pace.bitrate}", net.pace.bitrate in 800_000..3_000_000)
        assertTrue("${net.worst()} ms", net.worst() <= 150)
        assertTrue("${net.frames} frames", net.frames >= 20 * 20)
    }

    @Test
    fun aSuddenDropIsOverWithinASecondOrTwoAndQualityComesBack() {
        val net = Net(VideoPace(12_000_000))
        net.run(12_000)
        net.bps = 1_500_000.0
        net.run(2_000)
        net.run(5_000)
        assertTrue("${net.worst()} ms", net.worst() <= 150)
        net.bps = 50_000_000.0
        net.run(20_000)
        assertTrue("${net.pace.bitrate}", net.pace.bitrate >= 10_000_000)
    }

    @Test
    fun aSilentPcStopsTheVideoInsteadOfFillingMemory() {
        val pace = VideoPace(12_000_000)
        var sent = 0
        for (now in 1L..60_000L) if (now % 17 == 0L && pace.ready(now)) { pace.sent(8_000, now, now); sent++ }
        assertTrue("$sent", sent < 30)
        assertTrue(runCatching { pace.confirmed(10_000, 60_001) }.isFailure)
    }
}
