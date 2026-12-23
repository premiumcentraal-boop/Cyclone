package com.cyclone.mobile.gesture

import org.json.JSONArray
import org.json.JSONObject

/**
 * Where on the screen a sideways swipe can go without pressing something. Android counts a sideways movement that starts and
 * ends on the same row as a press, unless something there takes the movement: a carousel, tabs, a slider, a web page. So a
 * swipe over a list of settings opened one of them.
 */
object SidewaysLine {
    sealed interface Choice {
        /** The area is fine as it is. */
        data object Keep : Choice
        /** Swipe at this height instead: something slides there, or nothing is pressed there. */
        data class At(val y: Int) : Choice
        /** Every height presses a row; [row] is the one in the middle. */
        data class Presses(val row: String) : Choice
    }

    fun choose(nodes: JSONArray?, left: Int, top: Int, right: Int, bottom: Int): Choice {
        nodes ?: return Choice.Keep
        val seen = (0 until nodes.length()).mapNotNull { nodes.optJSONObject(it) }.filter { it.optBoolean("visibleToUser") }.mapNotNull(::thing)
        // The stroke itself runs over the middle part of the area, a little room at both ends.
        val from = left + (right - left) / 5; val to = right - (right - left) / 5
        fun slides(y: Int) = seen.any { it.slides && it.covers(from, to, y) }
        fun row(y: Int) = seen.filter { it.presses && it.covers(from, to, y) }.minByOrNull { it.bottom - it.top }
        val middle = (top + bottom) / 2
        val inTheMiddle = row(middle)
        if (inTheMiddle == null || slides(middle)) return Choice.Keep
        val heights = (0..(bottom - top) / 2 - ROOM_PX step 20).flatMap { listOf(middle - it, middle + it) }
        heights.firstOrNull { slides(it - ROOM_PX) && slides(it) && slides(it + ROOM_PX) }?.let { return Choice.At(it) }
        // A free height has nothing to press anywhere along it: a search bar may name only its words as the button.
        heights.firstOrNull { y -> seen.none { it.presses && it.left < right && it.right > left && it.top < y + ROOM_PX && it.bottom > y - ROOM_PX } }?.let { return Choice.At(it) }
        val said = seen.filter { it.inside(inTheMiddle) }.map { it.said }.firstOrNull { it.isNotBlank() }
        return Choice.Presses(said?.take(60) ?: "a row")
    }

    private class Thing(val left: Int, val top: Int, val right: Int, val bottom: Int, val presses: Boolean, val slides: Boolean, val said: String) {
        fun covers(from: Int, to: Int, y: Int) = left <= from && right >= to && y in top until bottom
        fun inside(o: Thing) = left >= o.left && top >= o.top && right <= o.right && bottom <= o.bottom
    }

    private fun thing(node: JSONObject): Thing? {
        val b = node.optJSONObject("bounds") ?: return null
        val (l, t, r, d) = listOf("left", "top", "right", "bottom").map { b.optInt(it) }
        val actions = node.optJSONArray("actions")?.toString().orEmpty()
        val low = d - t <= ROW_MAX_PX
        val scrolls = node.optBoolean("scrollable")
        val slides = SLIDES.containsMatchIn(node.optString("class")) || SIDE_ACTIONS.any { it in actions } || scrolls && low && r - l > d - t
        fun word(key: String) = if (node.isNull(key)) "" else node.optString(key).trim()
        return Thing(l, t, r, d, node.optBoolean("clickable") && node.optBoolean("enabled", true) && !scrolls && low, slides,
            if (node.optBoolean("editable")) "" else word("text").ifBlank { word("contentDescription") })
    }

    /** Things that take a sideways movement themselves, by the kind they tell Android. */
    private val SLIDES = Regex("(?i)pager|horizontalscroll|seekbar|slider|carousel|gallery|webview|surfaceview|textureview")
    /** Android's own numbers for scroll left and right, page left and right; the snapshot names them by number. */
    private val SIDE_ACTIONS = listOf("ACTION_16908345", "ACTION_16908347", "ACTION_16908360", "ACTION_16908361")
    /** Higher than this is a page or a card to swipe away, not a row. */
    private const val ROW_MAX_PX = 700
    private const val ROOM_PX = 40
    /** Half the height of the band a chosen line gets. */
    const val BAND_PX = 70
}
