package com.cyclone.mobile.gesture

import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/**
 * How far a page really moved: the same rows are looked up in the picture before and after. Only rows whose words, kind and
 * place across the page are the only ones like it count, and most of them must agree. A tall row that is cut off by an edge
 * is measured by its other end. What stands still (a bar at the top) doesn't count
 * against rows that did move.
 */
object ScrollSeen {
    /** Where a row begins and ends; null for an end that is cut off by the edge of the list. */
    private class Row(val top: Int?, val bottom: Int?, val words: String) { val said: Int get() = words.length }

    private class Shift(val by: Int, val at: Int, val said: Int)

    private const val WHOLE_SENTENCE = 25

    /** [forward]: which way the page was sent; what went the other way was pushed by something else (a banner), not scrolled. */
    fun outcome(before: JSONArray?, after: JSONArray?, top: Int, bottom: Int, forward: Boolean? = null): ScrollOutcome? {
        val twinsWas = HashMap<String, MutableList<Int>>(); val twinsNow = HashMap<String, MutableList<Int>>()
        val was = rows(before ?: return null, top, bottom, twinsWas)
        val now = rows(after ?: return null, top, bottom, twinsNow)
        // A picture, a map or a game: no words to go by.
        if (was.size < 3 || now.isEmpty()) return null
        val again = was.keys.filter { it in now }
        val shifts = again.mapNotNull { key ->
            val a = was.getValue(key); val b = now.getValue(key)
            val by = if (a.top != null && b.top != null) a.top - b.top else if (a.bottom != null && b.bottom != null) a.bottom - b.bottom else null
            by?.let { Shift(it, a.top ?: -1, a.said) }
        }
        val moved = shifts.filter { abs(it.by) > 3 }
        if (moved.isEmpty()) return when {
            shifts.size * 2 >= was.size -> {
                val gone = was.filterKeys { it !in now }.values
                val come = now.filterKeys { it !in was }.values
                // The buttons beside a video stay where they are while the video, its maker and its text are others. A clock or
                // a counter that went on is no other page.
                // Rows that read alike can't be followed, but when they stand elsewhere the page did move.
                if (gone.isEmpty() && come.isEmpty()) ScrollOutcome.Still.takeIf { twinsWas.mapValues { it.value.sorted() } == twinsNow.mapValues { it.value.sorted() } }
                else if ((come.map(::letters) - gone.map(::letters).toSet()).filter { it.length > 2 }.distinct().size >= 2) ScrollOutcome.Turned
                else null
            }
            // Seen again, but with neither end to measure by.
            again.size > shifts.size -> null
            else -> ScrollOutcome.Beyond
        }
        val sorted = moved.map { it.by }.sorted()
        val middle = sorted[sorted.size / 2]
        val agree = moved.filter { abs(it.by - middle) <= 6 }
        // One word can stand in two places of a page ("more", a link), and a link is often listed twice in the same spot. So a
        // whole sentence says it, or rows at different heights that moved alike.
        val sure = agree.any { it.said >= WHOLE_SENTENCE } || agree.map { it.at }.distinct().size >= if (was.size <= 4) 2 else 3
        // Something else changed (a banner went, a list grew): no clear answer is better than a wrong one.
        if (!sure || agree.size * 3 < moved.size * 2) return if (again.size * 4 < was.size) ScrollOutcome.Beyond else null
        if (forward != null && (middle > 0) != forward) return null
        return ScrollOutcome.Moved(abs(middle).toFloat())
    }

    private fun rows(nodes: JSONArray, top: Int, bottom: Int, twins: MutableMap<String, MutableList<Int>>): Map<String, Row> {
        val found = HashMap<String, Row?>()
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            if (!node.optBoolean("visibleToUser", true) || node.optBoolean("editable")) continue
            val said = word(node, "text").ifBlank { word(node, "contentDescription") }
            if (said.length < 2) continue
            val b = node.optJSONObject("bounds") ?: continue
            val t = b.optInt("top"); val d = b.optInt("bottom")
            if (d - t < 4 || d <= top || t >= bottom) continue
            val key = said + "|" + node.optString("class") + "|" + b.optInt("left") + "|" + (b.optInt("right") - b.optInt("left"))
            val row = Row(t.takeIf { it > top + 2 }, d.takeIf { it < bottom - 2 }, said)
            found[key] = if (key in found) null else row
            twins.getOrPut(key) { mutableListOf() } += t
        }
        twins.entries.removeAll { it.value.size < 2 }
        return found.mapNotNull { (key, row) -> row?.takeIf { it.top != null || it.bottom != null }?.let { key to it } }.toMap()
    }

    private fun letters(row: Row) = row.words.filterNot(Char::isDigit).trim()

    private fun word(node: JSONObject, key: String) = if (node.isNull(key)) "" else node.optString(key).trim()
}
