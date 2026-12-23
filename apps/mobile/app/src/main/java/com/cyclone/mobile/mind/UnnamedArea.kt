package com.cyclone.mobile.mind

/**
 * Driver 9.3: a page can read well and still hide what matters. A board, a photo, a map or a drawing has no named parts, so
 * the text of the page tells about everything around it and nothing about the thing itself. A tall stretch of the screen
 * without a single name says so, whatever the app; such a page comes with its picture, which saves a turn asking for one.
 */
object UnnamedArea {
    /** From this share of the screen's height without any name, the picture says more than the text. */
    const val SHARE = 0.36
    /** A frame around half the page names the page, not what is in it. */
    private const val FRAME = 0.30
    /** A line of text is about this share of the height tall (only its top is known). */
    private const val LINE = 0.02

    /** [spans]: top and bottom of each named control; [lines]: the top of each line of text. */
    fun share(height: Int, spans: List<Pair<Int, Int>>, lines: List<Int>): Double =
        stretch(height, spans, lines)?.let { (top, bottom) -> (bottom - top).toDouble() / height } ?: 0.0

    /** Top and bottom of the tallest stretch without a name. */
    fun stretch(height: Int, spans: List<Pair<Int, Int>>, lines: List<Int>): Pair<Int, Int>? {
        if (height <= 0) return null
        val named = (spans.filter { (top, bottom) -> bottom > top && bottom - top < height * FRAME } +
            lines.map { it to it + (height * LINE).toInt() })
            .map { (top, bottom) -> top.coerceIn(0, height) to bottom.coerceIn(0, height) }.sortedBy { it.first }
        var reached = 0
        var widest = 0 to 0
        for ((top, bottom) in named) {
            if (top - reached > widest.second - widest.first) widest = reached to top
            reached = maxOf(reached, bottom)
        }
        return if (height - reached > widest.second - widest.first) reached to height else widest
    }

    /**
     * Where a finger should go to move what is in the area [left]..[right], [top]..[bottom]. Nobody knows where in it the board or
     * picture ends, only that its middle is on it. So the finger lands at the middle or just before it, never at the far edge, where
     * it would touch the empty page beside it and nothing would move.
     */
    fun finger(direction: String, left: Int, top: Int, right: Int, bottom: Int): IntArray {
        val overX = (right - left) * PAST_MIDDLE; val overY = (bottom - top) * PAST_MIDDLE
        val x = (left + right) / 2; val y = (top + bottom) / 2
        return when (direction) {
            "up" -> intArrayOf(left, top, right, (y + overY).toInt())
            "down" -> intArrayOf(left, (y - overY).toInt(), right, bottom)
            "left" -> intArrayOf(left, top, (x + 2 * overX).toInt(), bottom)
            "right" -> intArrayOf((x - 2 * overX).toInt(), top, right, bottom)
            else -> intArrayOf(left, top, right, bottom)
        }
    }
    private const val PAST_MIDDLE = 0.12

    fun tells(height: Int, spans: List<Pair<Int, Int>>, lines: List<Int>): Boolean = share(height, spans, lines) >= SHARE
}

/** How light each small patch of a picture is, 0..255, row by row. */
class PictureShades(val columns: Int, val rows: Int, private val light: IntArray) {
    init { require(columns > 0 && rows > 0 && light.size == columns * rows) }

    /**
     * Whether the band from [from] to [to] (shares of the height) looks as it did in [before]. Null when the two can't be
     * compared. One patch that is clearly lighter or darker is a change: a piece on a board is small.
     */
    fun sameBand(before: PictureShades, from: Double, to: Double): Boolean? {
        if (before.columns != columns || before.rows != rows) return null
        val first = kotlin.math.ceil(from * rows).toInt().coerceIn(0, rows); val last = (to * rows).toInt().coerceIn(0, rows)
        if (last <= first) return null
        return (first * columns until last * columns).none { kotlin.math.abs(light[it] - before.light[it]) > NOISE }
    }

    private companion object { const val NOISE = 12 }
}
