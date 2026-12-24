package com.cyclone.mobile.fastpath

import com.cyclone.mobile.UiNodeSnapshot
import org.json.JSONArray
import org.json.JSONObject

/** Fresh IDs and fingerprints must describe the same execution surface at dispatch. */
object MutationGrounding {
    fun matches(requestedId: String, currentId: String?, observedFingerprint: String?, liveFingerprint: String?,
        expectedSession: String, expectedDisplay: Int, actualSession: String?, actualDisplay: Int?): Boolean =
        requestedId.isNotBlank() && requestedId == currentId &&
            expectedSession == actualSession && expectedDisplay == actualDisplay &&
            !observedFingerprint.isNullOrBlank() && observedFingerprint == liveFingerprint

    /**
     * A scroll may go on when only something on the page moved on, such as a running clock: it presses nothing, and its area is
     * looked up again on the live screen. The observation must still be the current one, of the same app and surface.
     */
    fun scrollMatches(requestedId: String, currentId: String?, observedPackage: String?, livePackage: String?,
        expectedSession: String, expectedDisplay: Int, actualSession: String?, actualDisplay: Int?): Boolean =
        requestedId.isNotBlank() && requestedId == currentId &&
            expectedSession == actualSession && expectedDisplay == actualDisplay &&
            !observedPackage.isNullOrBlank() && observedPackage == livePackage

    /**
     * A drawn line may go on when only words moved on, such as a clock or a score: every control must still be where it was
     * in the picture the line was drawn on. What lies under the line is judged on the live screen either way.
     */
    fun sameLayout(observed: JSONArray?, live: List<UiNodeSnapshot>): Boolean {
        observed ?: return false
        val then = (0 until observed.length()).mapNotNull { observed.optJSONObject(it) }
            .filter { it.optBoolean("visibleToUser") && (it.optBoolean("clickable") || it.optBoolean("scrollable") || it.optBoolean("editable")) }
            .map { node -> node.optString("class") + (node.optJSONObject("bounds")?.let { b ->
                listOf("left", "top", "right", "bottom").joinToString(",", "@") { b.optInt(it).toString() } } ?: "@?") }
        val now = live.filter { it.visibleToUser && (it.clickable || it.scrollable || it.editable) }
            .map { "${it.className}@${it.bounds.left},${it.bounds.top},${it.bounds.right},${it.bounds.bottom}" }
        return then == now
    }

    /**
     * A swipe may go on when the page moved on elsewhere (a score, an ad, a feed that plays): what lies under the finger's
     * way must still be what was seen there. Whether it may touch those things is judged on the live screen as always.
     */
    fun sameUnder(observed: JSONArray?, live: List<UiNodeSnapshot>, left: Int, top: Int, right: Int, bottom: Int): Boolean {
        observed ?: return false
        fun crosses(l: Int, t: Int, r: Int, b: Int) = l < right && r > left && t < bottom && b > top
        val then = (0 until observed.length()).mapNotNull { observed.optJSONObject(it) }
            .filter { it.optBoolean("visibleToUser") && (it.optBoolean("clickable") || it.optBoolean("scrollable") || it.optBoolean("editable")) }
            .mapNotNull { node ->
                val b = node.optJSONObject("bounds") ?: return false
                val at = listOf("left", "top", "right", "bottom").map { b.optInt(it) }
                if (crosses(at[0], at[1], at[2], at[3])) node.optString("class") + at.joinToString(",", "@") else null
            }
        val now = live.filter { it.visibleToUser && (it.clickable || it.scrollable || it.editable) &&
                crosses(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom) }
            .map { "${it.className}@${it.bounds.left},${it.bounds.top},${it.bounds.right},${it.bounds.bottom}" }
        return then == now
    }

    /**
     * A sideways movement can archive or delete the row it starts on, and in a list the next row takes the same place when a
     * new one arrives. So the words count too: those of every row the box touches and, unless [rowsOnly], any other words in
     * the box.
     */
    fun sameWords(observed: JSONArray?, live: List<UiNodeSnapshot>, left: Int, top: Int, right: Int, bottom: Int, rowsOnly: Boolean): Boolean {
        observed ?: return false
        class Thing(val at: List<Int>, val clickable: Boolean, val said: String)
        fun words(things: List<Thing>): List<String> {
            val touched = things.filter { it.at[0] < right && it.at[2] > left && it.at[1] < bottom && it.at[3] > top }
            val rows = touched.filter { it.clickable && it.at[3] - it.at[1] <= ROW_MAX_PX }
            return things.filter { t -> t.said.isNotBlank() && (!rowsOnly && t in touched ||
                rows.any { r -> t.at[0] >= r.at[0] && t.at[1] >= r.at[1] && t.at[2] <= r.at[2] && t.at[3] <= r.at[3] }) }.map { it.said + "@" + it.at }
        }
        fun JSONObject.word(key: String) = if (isNull(key)) "" else optString(key).take(500)
        val then = (0 until observed.length()).mapNotNull { observed.optJSONObject(it) }.filter { it.optBoolean("visibleToUser") }.map { node ->
            val b = node.optJSONObject("bounds") ?: return false
            Thing(listOf("left", "top", "right", "bottom").map { b.optInt(it) }, node.optBoolean("clickable"),
                (if (node.optBoolean("editable")) "" else node.word("text")) + " " + node.word("contentDescription"))
        }
        val now = live.filter { it.visibleToUser }.map { Thing(listOf(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom), it.clickable,
            (if (it.editable) "" else it.text.take(500)) + " " + it.contentDescription.take(500)) }
        return words(then) == words(now)
    }

    /** Higher than this is a page or a card stack, not a row of a list. */
    private const val ROW_MAX_PX = 700

    /**
     * A press or a text may go on when the page moved on elsewhere (a stopwatch, a live score, an ad): the thing itself must
     * be exactly where and what it was, with nothing new over it. [words] off for a text box, whose own text may change. The
     * executor still finds it again on the live page, and the approval check still reads the live words.
     */
    fun sameTarget(target: JSONObject?, observed: JSONArray?, live: List<UiNodeSnapshot>, words: Boolean): Boolean {
        val b = target?.optJSONObject("bounds") ?: return false
        val (l, t, r, d) = listOf("left", "top", "right", "bottom").map { b.optInt(it, -1) }
        if (l < 0 || t < 0 || r <= l || d <= t) return false
        return sameThings(observed, live, words) { x -> x[0] >= l && x[1] >= t && x[2] <= r && x[3] <= d } && sameUnder(observed, live, l, t, r, d)
    }

    /**
     * Driver 9.7: text goes to the box with the cursor, wherever it stands. While suggestions load, a search bar grows, shrinks
     * and gets other buttons, and one of three texts was refused for it, though the cursor stood in the very same box. It must be
     * the only one with its name, and the one the text was meant for.
     */
    fun sameBox(target: JSONObject?, live: List<UiNodeSnapshot>): Boolean {
        val id = target?.optString("resourceId").orEmpty()
        if (id.isBlank() || target?.optBoolean("password") == true) return false
        val box = live.singleOrNull { it.visibleToUser && it.editable && it.resourceId == id } ?: return false
        return box.focused && !box.password && box.enabled
    }

    /**
     * The box that had the cursor in the picture: what "type into the box with the cursor" means. Such a text names no box,
     * so nothing could be compared and it only went through on a page that stood entirely still.
     */
    fun cursorBox(observed: JSONArray?): JSONObject? = observed?.let { all ->
        (0 until all.length()).mapNotNull { all.optJSONObject(it) }
            .singleOrNull { it.optBoolean("visibleToUser") && it.optBoolean("editable") && it.optBoolean("focused") }
    }

    /** The same for a place on the screen: everything that lies over that point is what was seen there. */
    fun sameAt(observed: JSONArray?, live: List<UiNodeSnapshot>, x: Int, y: Int): Boolean =
        sameThings(observed, live, words = true) { b -> x >= b[0] && x < b[2] && y >= b[1] && y < b[3] }

    /** Everything visible that [there] picks is the same as in the picture, and there is something. */
    private fun sameThings(observed: JSONArray?, live: List<UiNodeSnapshot>, words: Boolean, there: (IntArray) -> Boolean): Boolean {
        observed ?: return false
        fun line(kind: String, id: String, at: IntArray, text: String, about: String) =
            kind + "|" + id + "|" + at.joinToString(",") + if (words) "|$text|$about" else ""
        fun JSONObject.word(key: String) = if (isNull(key)) "" else optString(key)
        val then = (0 until observed.length()).mapNotNull { observed.optJSONObject(it) }.filter { it.optBoolean("visibleToUser") }.mapNotNull { node ->
            val b = node.optJSONObject("bounds") ?: return false
            val at = intArrayOf(b.optInt("left"), b.optInt("top"), b.optInt("right"), b.optInt("bottom"))
            if (there(at)) line(node.word("class"), node.word("resourceId"), at,
                // What a text box holds never leaves the phone, so it isn't in the picture either.
                if (node.optBoolean("editable")) "" else node.word("text"), node.word("contentDescription")) else null
        }
        val now = live.filter { it.visibleToUser }.mapNotNull { node ->
            val at = intArrayOf(node.bounds.left, node.bounds.top, node.bounds.right, node.bounds.bottom)
            if (there(at)) line(node.className, node.resourceId, at, if (node.editable) "" else node.text, node.contentDescription) else null
        }
        return then.isNotEmpty() && then == now
    }

    fun verifiedTransition(executed: Boolean, changed: Boolean?, expectationVerified: Boolean = false): Boolean =
        executed && (expectationVerified || changed == true)

    /**
     * Planner landings (open_app / launch_intent / home / wait) change the foreground
     * package. Requiring the pre-launch observation ID turns launcher churn into
     * STALE_OBSERVATION and skips the launch. UI tools still need a fresh target.
     */
    fun requiredFor(tool: String): Boolean =
        FastPathSurface.roleForPhoneTool(tool) == FastPathToolRole.UI
}
