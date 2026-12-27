package com.cyclone.mobile.gesture

import org.json.JSONArray
import org.json.JSONObject

/**
 * The loop of one scroll: what was played is remembered until the page has been looked at again, then what the page did is
 * compared with what was expected, and the feel of that list is corrected. It also tells in plain words how far it went.
 */
object ScrollSense {
    /** What was played: on which list, between which edges, and what it should do. */
    data class Played(val key: String, val purpose: ScrollPurpose, val planned: PlannedScroll, val top: Int, val bottom: Int,
        val density: Float, val feel: ScrollFeel,
        /** Which item the list is on the page and which way it went, to see whether it can still go on. */
        val path: String = "", val forward: Boolean = true) {
        val visiblePx: Float get() = (bottom - top).coerceAtLeast(1).toFloat()

        fun toJson(): JSONObject = JSONObject().put("list", key).put("purpose", purpose.name.lowercase())
            .put("aim", share(planned.aimPx / visiblePx)).put("expected", share(planned.expectedPx / visiblePx))
            .put("travelPx", planned.stroke.travelPx.toInt()).put("liftPxPerS", planned.stroke.liftPxPerS.toInt())
            .put("ending", planned.swipe.ending.name.lowercase()).put("feel", feel.toJson())
    }

    /** What came of it, for the run record and for whoever asked for the scroll. */
    data class Felt(val outcome: ScrollOutcome, val share: Float?, val expected: Float, val feel: ScrollFeel, val purpose: ScrollPurpose,
        /** The list can go no further this way. */
        val ended: Boolean = false, val forward: Boolean = true) {
        fun toJson(): JSONObject = JSONObject().put("outcome", when (outcome) {
            is ScrollOutcome.Moved -> "moved"; ScrollOutcome.Beyond -> "beyond"; ScrollOutcome.Turned -> "turned"; ScrollOutcome.Still -> "still" })
            .put("share", share?.let(::share) ?: JSONObject.NULL).put("expected", share(expected)).put("ended", ended).put("feel", feel.toJson())

        /** One short sentence, only when it helps to decide what to do next. */
        fun words(): String? = when {
            outcome is ScrollOutcome.Still -> STILL
            outcome is ScrollOutcome.Turned -> "The next one is showing.".takeIf { forward }
            ended && share != null && share <= 1f -> "It moved ${(share * 100).toInt()}% of the visible part and is now at the ${if (forward) "end" else "top"}."
            outcome is ScrollOutcome.Beyond && !feel.turnsPages && purpose != ScrollPurpose.FAR ->
                "It went further than what was in sight, so some rows may have been passed over."
            outcome is ScrollOutcome.Moved && purpose != ScrollPurpose.FAR && share != null && share <= 1f ->
                "It moved ${(share * 100).toInt()}% of the visible part; nothing was passed over."
            else -> null
        }
    }

    const val STILL = "Nothing moved: this is probably the end of the list."
    private const val MOST = 8
    private val waiting = object : LinkedHashMap<String, Played>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Played>): Boolean = size > MOST
    }

    @Synchronized fun played(commandId: String?, played: Played) { if (commandId != null) waiting[commandId] = played }

    @Synchronized fun last(commandId: String?): Played? = waiting[commandId]

    @Synchronized private fun take(commandId: String): Played? = waiting.remove(commandId)

    /** Null when this was no scroll by the thumb, or the page has no words to go by. */
    fun felt(commandId: String, before: JSONArray?, after: JSONArray?): Felt? {
        val was = take(commandId) ?: return null
        val outcome = ScrollSeen.outcome(before, after, was.top, was.bottom) ?: return null
        val ended = ended(after, was.path, was.forward)
        val before = ScrollFeelBook.of(null, was.key)
        // Stopped by the end of the list: that is not how it answers a finger.
        val cut = ended && outcome is ScrollOutcome.Moved && outcome.px < was.planned.expectedPx
        val known = if (cut) before else before.learn(was.planned.stroke, outcome, was.visiblePx, was.density)
        ScrollFeelBook.keep(was.key, known)
        return Felt(outcome, (outcome as? ScrollOutcome.Moved)?.let { it.px / was.visiblePx }, was.planned.expectedPx / was.visiblePx, known, was.purpose,
            ended, was.forward)
    }

    private fun ended(nodes: JSONArray?, path: String, forward: Boolean): Boolean {
        if (nodes == null || path.isBlank()) return false
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i)?.takeIf { it.optString("path") == path && it.optBoolean("scrollable") } ?: continue
            val can = node.optJSONArray("actions")?.let { a -> (0 until a.length()).map(a::optString) }.orEmpty()
            return ScrollTarget.atEnd(can, forward)
        }
        return false
    }

    private fun share(v: Float) = Math.round(v * 100) / 100.0
}
