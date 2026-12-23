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
    fun share(height: Int, spans: List<Pair<Int, Int>>, lines: List<Int>): Double {
        if (height <= 0) return 0.0
        val named = (spans.filter { (top, bottom) -> bottom > top && bottom - top < height * FRAME } +
            lines.map { it to it + (height * LINE).toInt() })
            .map { (top, bottom) -> top.coerceIn(0, height) to bottom.coerceIn(0, height) }.sortedBy { it.first }
        var reached = 0
        var widest = 0
        for ((top, bottom) in named) {
            widest = maxOf(widest, top - reached)
            reached = maxOf(reached, bottom)
        }
        return maxOf(widest, height - reached).toDouble() / height
    }

    fun tells(height: Int, spans: List<Pair<Int, Int>>, lines: List<Int>): Boolean = share(height, spans, lines) >= SHARE
}
