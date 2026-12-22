package com.cyclone.mobile.share

/**
 * Keeps live video from falling behind. The PC confirms each piece it received; when confirmations take longer than the
 * network's own best time, a queue is growing somewhere, so sharpness goes down first and frames are skipped second.
 * Frames are only ever skipped before they are encoded: a video frame that depends on a missing one can't be shown.
 */
class VideoPace(private val maxBps: Int, private val minBps: Int = 300_000, startBps: Int = maxBps / 3) {
    private class Sent(val number: Long, val bytes: Int, val at: Long, val shotAt: Long)
    private val waiting = ArrayDeque<Sent>()
    private var number = 0L
    private var waitingBytes = 0L
    private var bestNow = Long.MAX_VALUE
    private var bestBefore = Long.MAX_VALUE
    private var bestSince = 0L
    private var changedAt = 0L
    private var calmSince = 0L

    @get:Synchronized var bitrate = startBps.coerceIn(minBps, maxBps); private set
    /** From the moment the screen was drawn until the PC's confirmation came back, for the last confirmed piece. */
    @get:Synchronized var behindMs = 0L; private set

    @Synchronized
    fun sent(bytes: Int, shotAt: Long, now: Long): Long {
        waiting += Sent(++number, bytes, now, shotAt)
        waitingBytes += bytes
        return number
    }

    /** The PC has everything up to [upTo]. */
    @Synchronized
    fun confirmed(upTo: Long, now: Long) {
        require(upTo <= number) { "confirmed more than was sent" }
        var last: Sent? = null
        while (waiting.isNotEmpty() && waiting.first().number <= upTo) last = waiting.removeFirst().also { waitingBytes -= it.bytes }
        val piece = last ?: return
        val took = now - piece.at
        behindMs = now - piece.shotAt
        if (now - bestSince > WINDOW_MS) { bestBefore = bestNow; bestNow = Long.MAX_VALUE; bestSince = now }
        bestNow = minOf(bestNow, took)
        // What a piece of this size may take at today's quality is not a queue.
        judge(took - best() - piece.bytes * 8_000L / bitrate / 2, now)
    }

    /** May another frame be encoded? No while the network still has to swallow the earlier ones. */
    @Synchronized
    fun ready(now: Long): Boolean {
        val oldest = waiting.firstOrNull() ?: return true
        val late = now - oldest.at - best()
        if (late > LATE_MS) judge(late, now)
        val room = maxOf(MIN_ROOM, bitrate / 8 * (best() + ROOM_MS) / 1000)
        return late <= LATE_MS && waitingBytes <= room
    }

    private fun best(): Long = minOf(bestNow, bestBefore).let { if (it == Long.MAX_VALUE) FIRST_GUESS_MS else it }

    private fun judge(queueMs: Long, now: Long) {
        if (queueMs > QUEUE_MS) {
            calmSince = now
            if (now - changedAt >= DOWN_EVERY_MS) { bitrate = maxOf(minBps, (bitrate * 0.7).toInt()); changedAt = now }
        } else if (now - maxOf(calmSince, changedAt) >= UP_EVERY_MS) {
            bitrate = minOf(maxBps.toLong(), bitrate + bitrate / 10L).toInt(); changedAt = now
        }
    }

    private companion object {
        const val WINDOW_MS = 10_000L
        const val FIRST_GUESS_MS = 60L
        const val QUEUE_MS = 25L
        const val LATE_MS = 100L
        const val ROOM_MS = 60L
        const val MIN_ROOM = 12_000L
        const val DOWN_EVERY_MS = 200L
        const val UP_EVERY_MS = 500L
    }
}
