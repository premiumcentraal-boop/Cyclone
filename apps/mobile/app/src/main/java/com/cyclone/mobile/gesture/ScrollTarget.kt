package com.cyclone.mobile.gesture

import com.cyclone.mobile.ElementSelector
import com.cyclone.mobile.SelectorEngine
import com.cyclone.mobile.UiBounds
import com.cyclone.mobile.UiNodeSnapshot
import com.cyclone.mobile.UiSnapshot

/**
 * Which area a scroll moves. A page can have areas inside each other, and the outer one often can't go further:
 * Settings, "About phone" has an outer area that only goes back up, with the real list inside it.
 *
 * The area the caller named wins. If it can't move that way, an area inside it that can is used. Naming something that
 * isn't an area (a row) means the area around it. Without a name: the outermost area that can move that way, upright
 * before sideways. If none says it can, the first one, as before.
 */
object ScrollTarget {
    data class Area(val node: UiNodeSnapshot, val chosenBy: String)

    private const val UP = "ACTION_16908344"
    private const val LEFT = "ACTION_16908345"
    private const val DOWN = "ACTION_16908346"
    private const val RIGHT = "ACTION_16908347"

    fun choose(snapshot: UiSnapshot, selector: ElementSelector?, forward: Boolean): Area? {
        val areas = snapshot.nodes.filter { it.scrollable && it.visibleToUser }
        named(snapshot, selector)?.let { named ->
            if (named.scrollable) {
                if (canMove(named, forward)) return Area(named, "named")
                val inside = areas.filter { it.windowId == named.windowId && it.path.startsWith(named.path + "/") && canMove(it, forward) }
                return best(inside)?.let { Area(it, "inside_named") } ?: Area(named, "named")
            }
            val around = areas.filter { it.windowId == named.windowId && named.path.startsWith(it.path + "/") }.sortedByDescending { it.depth }
            (around.firstOrNull { canMove(it, forward) } ?: around.firstOrNull())?.let { return Area(it, "around_named") }
        }
        // Only the window the first area is in: a list in another window (the keyboard's) is not what was meant.
        val first = areas.firstOrNull() ?: return snapshot.nodes.firstOrNull { it.scrollable }?.let { Area(it, "first") }
        return best(areas.filter { it.windowId == first.windowId && canMove(it, forward) })?.let { Area(it, "can_move") } ?: Area(first, "first")
    }

    /**
     * The part of the page a thumb can move when no area says it scrolls (drawn pages, some web pages and games never do):
     * the middle of the one app window in front, above a keyboard. Null when there is no such window, on the home screen
     * (a thumb there opens the notifications) and on Android's own screens.
     */
    fun page(snapshot: UiSnapshot, launcher: Boolean, own: String): UiBounds? {
        val app = snapshot.packageName ?: return null
        if (launcher || app == own || app == "android" || app == "com.android.systemui" || app.endsWith(".permissioncontroller")) return null
        val window = snapshot.windows.singleOrNull { it.type == APPLICATION && it.active && it.focused } ?: return null
        if (snapshot.nodes.none { it.windowId == window.id && it.visibleToUser }) return null
        val b = window.bounds
        val keyboard = snapshot.windows.filter { it.type == KEYBOARD && it.bounds.bottom > it.bounds.top }.minOfOrNull { it.bounds.top }
        val bottom = minOf(b.bottom, keyboard ?: b.bottom)
        val height = bottom - b.top
        if (height < 400 || b.right - b.left < 200) return null
        return UiBounds(b.left, b.top + (height * 0.2f).toInt(), b.right, b.top + (height * 0.8f).toInt())
    }

    private const val APPLICATION = 1
    private const val KEYBOARD = 2

    fun canMove(node: UiNodeSnapshot, forward: Boolean): Boolean = canMove(node.actions, forward)

    private fun canMove(actions: List<String>, forward: Boolean): Boolean =
        (if (forward) listOf("ACTION_SCROLL_FORWARD", DOWN) else listOf("ACTION_SCROLL_BACKWARD", UP)).any { it in actions }

    /** The area says it can go back but not on (or the reverse). One that says neither is not known to be at its end. */
    fun atEnd(node: UiNodeSnapshot, forward: Boolean): Boolean = atEnd(node.actions, forward)

    fun atEnd(actions: List<String>, forward: Boolean): Boolean = !canMove(actions, forward) && canMove(actions, !forward)

    /** The area's own description can miss the match (its label is borrowed from what is in it); its place can't. */
    private fun named(snapshot: UiSnapshot, selector: ElementSelector?): UiNodeSnapshot? {
        if (selector == null || selector.isEmpty()) return null
        return SelectorEngine.resolve(snapshot, selector, 1).firstOrNull()?.node
            ?: selector.path?.let { path -> snapshot.nodes.firstOrNull { it.path == path } }
    }

    private fun best(areas: List<UiNodeSnapshot>): UiNodeSnapshot? = areas.firstOrNull { !sideways(it) } ?: areas.firstOrNull()

    private fun sideways(node: UiNodeSnapshot): Boolean {
        if (UP in node.actions || DOWN in node.actions) return false
        return LEFT in node.actions || RIGHT in node.actions || node.className.contains("HorizontalScroll") ||
            node.className.contains("ViewPager") || node.bounds.width > node.bounds.height * 1.6f
    }
}
