package com.cyclone.mobile.mind

/**
 * The moves of one run in a few lines, however long it takes: how it began, how it ended, and an honest count of what lies
 * between. "In a new tab" and "start a new game" are proved by the first moves; a diary of only the last ones made a
 * twenty-minute task that was done right end in doubt.
 */
class MoveDiary(private val first: Int = 14, private val last: Int = 26) {
    private val head = mutableListOf<String>()
    private val tail = ArrayDeque<Pair<String, String>>()
    private val between = linkedMapOf<String, Int>()

    @Synchronized fun add(tool: String, line: String) {
        if (head.size < first) { head += line; return }
        tail.addLast(tool to line)
        while (tail.size > last) tail.removeFirst().let { (old, _) -> between[old] = (between[old] ?: 0) + 1 }
    }

    /** Oldest first. */
    @Synchronized fun lines(): List<String> = head + listOfNotNull(gap()) + tail.map { it.second }

    private fun gap(): String? = if (between.isEmpty()) null else
        "(${between.values.sum()} more moves in between, not written out: " +
            between.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ${it.value}x" } + ")"
}
