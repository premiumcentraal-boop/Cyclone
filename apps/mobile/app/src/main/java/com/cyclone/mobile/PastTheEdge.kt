package com.cyclone.mobile

/**
 * A web page hands Android everything it holds, also what was scrolled away: on a long article four of five items lay past the
 * edge, squeezed flat against it. Reading them cost most of the time of every move, and because a reading stops at a fixed
 * number of items, far down a page the items that had gone by used it all up and the page itself was no longer seen.
 *
 * Only what is certainly gone is left out. A flat item is not enough: many sites keep the whole page in a wrapper without any
 * height. The browser says where an item really is, so a wrapper is told from a line of text that has a size and is elsewhere.
 * Blocks of words are not opened; everything that can hold a form, a fixed bar or another area is read through as before.
 */
object PastTheEdge {
    private const val KEY = "AccessibilityNodeInfo."
    const val ROLE = KEY + "chromeRole"
    const val TOP = KEY + "unclippedTop"
    const val BOTTOM = KEY + "unclippedBottom"
    const val LEFT = KEY + "unclippedLeft"
    const val RIGHT = KEY + "unclippedRight"

    /** Names of the web standard for things made of words or a picture. A list, a table or a plain box is not one of them. */
    private val WORDS = setOf("paragraph", "heading", "staticText", "inlineTextBox", "link", "image", "superscript", "subscript",
        "listMarker", "code", "emphasis", "strong", "time", "lineBreak", "mark", "abbr")

    /** Where the browser says the item really is; null when it says nothing about it (an ordinary app). */
    fun real(bounds: UiBounds, said: (String) -> Int?): UiBounds? {
        val top = said(TOP); val bottom = said(BOTTOM); val left = said(LEFT); val right = said(RIGHT)
        if (top == null && bottom == null && left == null && right == null) return null
        return UiBounds(left ?: bounds.left, top ?: bounds.top, right ?: bounds.right, bottom ?: bounds.bottom)
    }

    /** Nothing of it is on the screen, and it does have a size: it stands somewhere past the edge. */
    fun gone(bounds: UiBounds, real: UiBounds?): Boolean = real != null && (bounds.width == 0 || bounds.height == 0) &&
        real.width > 2 && real.height > 2

    const val HEADING = 4
    /** The heading that says just that: nothing better can follow. */
    const val EXACT = 5

    /** How well an item answers to the words looked for: a heading, then the words themselves, then a line that holds them. */
    fun worth(said: String, role: String?, wanted: String): Int = when {
        said.isEmpty() -> 0
        // Not in this order, but every word of it is there.
        wanted !in said -> if (said.length <= 200 && wanted.length > 2 && wanted.split(' ').let { all -> all.size > 1 && all.all { it in said } }) 1 else 0
        // "Chapter 10" holds "chapter 1", but is another one.
        !Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(wanted) + "(?![\\p{L}\\p{N}])").containsMatchIn(said) -> 1
        role == "heading" -> if (said == wanted) EXACT else if (said.length <= wanted.length + 12) HEADING else 3
        said == wanted -> 3
        said.length <= 200 -> 2
        else -> 1
    }

    fun words(role: String?): Boolean = role in WORDS

    /** A block of words past the edge need not be opened. With nothing inside, it doesn't matter what it is. */
    fun closed(role: String?, children: Int): Boolean = children == 0 || role in WORDS
}
