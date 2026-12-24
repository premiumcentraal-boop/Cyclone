package com.cyclone.mobile.policy

import com.cyclone.mobile.UiBounds
import com.cyclone.mobile.UiNodeSnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyPadTest {
    private fun node(label: String, at: Int, parent: String = "pad", editable: Boolean = false, focused: Boolean = false, password: Boolean = false,
        width: Int = 255, height: Int = 246, visible: Boolean = true) = UiNodeSnapshot("n$at", "0/$at", parent, emptyList(), 1, 1, "android.widget.ImageButton",
        if (editable) "textbox" else "button", if (editable) label else "", if (editable) "" else label, "", UiBounds(at % 4 * 266, 1000 + at / 4 * 257,
        at % 4 * 266 + width, 1000 + at / 4 * 257 + height), clickable = !editable, longClickable = false, editable = editable, scrollable = false,
        enabled = true, selected = false, checked = false, checkable = false, focused = focused, focusable = true, visibleToUser = visible, password = password)

    private val box = node("384×17", 40, "page", editable = true, focused = true)
    private val digits = (0..9).map { node("$it", it) }
    private val key = node("Delete", 11)

    @Test fun theBackspaceOfAKeypadOnlyTakesBackWhatWasTyped() {
        for (word in listOf("Delete", "Backspace", "wissen")) node(word, 11).let { assertTrue(word, KeyPad.erases(digits + box + it, it)) }
        val telephone = listOf("0", "1", "2 ABC", "3, DEF", "4 GHI", "5 JKL", "6 MNO", "7 PQRS", "8 TUV", "9 WXYZ").mapIndexed { i, s -> node(s, i) }
        assertTrue("a telephone's keys", KeyPad.erases(telephone + box + key, key))
    }

    @Test fun everyOtherDeleteKeepsAsking() {
        assertFalse("no pad around it", KeyPad.erases(listOf(box, key), key))
        assertFalse("no cursor in a box", KeyPad.erases(digits + node("384", 40, "page", editable = true) + key, key))
        assertFalse("a secret box", KeyPad.erases(digits + node("", 40, "page", editable = true, focused = true, password = true) + key, key))
        assertFalse("half a pad", KeyPad.erases(digits.take(5) + box + key, key))
        node("Delete", 11, "toolbar").let { assertFalse("a button of the page above the pad", KeyPad.erases(digits + box + it, it)) }
        node("Delete", 11, width = 900).let { assertFalse("a wide button under the pad", KeyPad.erases(digits + box + it, it)) }
        for (word in listOf("Delete contact", "Delete all", "Remove", "Send")) node(word, 11).let { assertFalse(word, KeyPad.erases(digits + box + it, it)) }
    }
}
