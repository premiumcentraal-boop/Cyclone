package com.cyclone.mobile.policy

import com.cyclone.mobile.UiNodeSnapshot

/**
 * The backspace key of a keypad an app draws itself. Its only name is "Delete", so correcting a wrong digit asked the owner to
 * approve that something was deleted. It takes away what was just typed and nothing else. Known by its place, not by an app:
 * a key like the digits beside it, with the cursor in an ordinary text box. A Delete button anywhere else keeps asking.
 */
object KeyPad {
    private val erase = setOf("delete", "del", "backspace", "erase", "wissen", "verwijderen")
    /** "7", or "7 PQRS" on a telephone. */
    private val digit = Regex("^([0-9])([ ,.]*[a-z]{3,4})?$")
    private const val DIGITS = 9

    fun erases(nodes: List<UiNodeSnapshot>, control: UiNodeSnapshot): Boolean {
        val words = words(control)
        if (control.editable || control.password || words.isEmpty() || words.any { it !in erase }) return false
        val cursor = nodes.filter { it.windowId == control.windowId && it.visibleToUser && it.editable && it.focused }
        if (cursor.size != 1 || cursor.single().password) return false
        val digits = nodes.filter { it.windowId == control.windowId && it.visibleToUser && it.clickable && !it.editable &&
            it.parentId == control.parentId && alike(it, control) }
            .mapNotNull { key -> words(key).firstNotNullOfOrNull { digit.find(it)?.groupValues?.get(1) } }
        return digits.toSet().size >= DIGITS
    }

    private fun words(node: UiNodeSnapshot) =
        listOf(node.text, node.contentDescription).map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    /** Keys of one pad are of one size. */
    private fun alike(a: UiNodeSnapshot, b: UiNodeSnapshot): Boolean {
        fun near(x: Int, y: Int) = x > 0 && y > 0 && kotlin.math.abs(x - y) * 5 <= maxOf(x, y)
        return near(a.bounds.right - a.bounds.left, b.bounds.right - b.bounds.left) && near(a.bounds.bottom - a.bounds.top, b.bounds.bottom - b.bounds.top)
    }
}
