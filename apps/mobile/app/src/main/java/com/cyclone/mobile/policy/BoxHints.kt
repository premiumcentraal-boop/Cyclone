package com.cyclone.mobile.policy

import com.cyclone.mobile.UiNodeSnapshot

/**
 * What an empty text box asks for, when the app draws it as a loose text inside the box instead of naming it. Such a "Search apps"
 * is gone as soon as something is typed, so Enter in a plain search box asked the owner to approve a message nobody was sending.
 *
 * The words are read only while the box is empty, so they are the app's own and never what somebody typed. They count for that
 * same box for as long as every look at its window still shows it at the same place; one look without it and they are forgotten.
 * A web page is left out: there the text inside a box can be what was typed.
 */
class BoxHints {
    private class Asked(val window: Int, val path: String, val id: String, val left: Int, val top: Int, val words: String)

    private var known = emptyList<Asked>()

    /** Fills in the hint of boxes that have none. To be called on every reading, before labels are folded together. */
    @Synchronized fun fill(nodes: MutableList<UiNodeSnapshot>) {
        val web = nodes.filter { it.className.substringAfterLast('.') == "WebView" }.map { it.windowId to it.path + "/" }
        val now = mutableListOf<Asked>()
        nodes.forEachIndexed { i, box ->
            if (!box.editable || box.password || box.hint.isNotBlank() || box.className.substringAfterLast('.') != "EditText" ||
                web.any { (window, under) -> window == box.windowId && box.path.startsWith(under) }) return@forEachIndexed
            val words = if (box.text.isBlank()) nodes.filter { it.windowId == box.windowId && it.path.startsWith(box.path + "/") && it.visibleToUser &&
                !it.editable && it.className.substringAfterLast('.') == "TextView" && it.text.isNotBlank() }.singleOrNull()?.text?.trim()?.take(120)
            else known.firstOrNull { it.window == box.windowId && it.path == box.path && it.id == box.resourceId && it.left == box.bounds.left && it.top == box.bounds.top }?.words
            if (words.isNullOrEmpty()) return@forEachIndexed
            now += Asked(box.windowId, box.path, box.resourceId, box.bounds.left, box.bounds.top, words)
            nodes[i] = box.copy(hint = words)
        }
        known = now
    }
}
