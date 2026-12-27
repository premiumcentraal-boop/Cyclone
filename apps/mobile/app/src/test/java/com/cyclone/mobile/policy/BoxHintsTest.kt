package com.cyclone.mobile.policy

import com.cyclone.mobile.UiBounds
import com.cyclone.mobile.UiNodeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoxHintsTest {
    private fun node(path: String, text: String = "", type: String = "android.view.View", editable: Boolean = false, top: Int = 145, window: Int = 7, password: Boolean = false) =
        UiNodeSnapshot("$window:$path", path, null, emptyList(), 1, window, type, if (editable) "textbox" else "text", text, "", "", UiBounds(176, top, 904, top + 150),
            clickable = editable, longClickable = false, editable = editable, scrollable = false, enabled = true, selected = false, checked = false, checkable = false,
            focused = editable, focusable = true, visibleToUser = true, password = password)
    private fun box(text: String, top: Int = 145, path: String = "0/1/0", password: Boolean = false) = node(path, text, "android.widget.EditText", editable = true, top = top, password = password)
    private fun words(text: String, path: String = "0/1/0/0") = node(path, text, "android.widget.TextView")
    private fun BoxHints.look(vararg nodes: UiNodeSnapshot): List<UiNodeSnapshot> = nodes.toMutableList().also(::fill)
    private fun List<UiNodeSnapshot>.hint() = first { it.editable }.hint

    /** The Pixel run of 27 December 2026: a store's search box, empty and then with a word in it. */
    @Test fun aSearchBoxStaysOneWhenItsWordsMakeRoomForWhatIsTyped() {
        val hints = BoxHints()
        assertEquals("Search Apps & Games", hints.look(node("0"), box(""), words("Search Apps & Games")).hint())
        val typed = hints.look(node("0"), box("Firefox"), node("0/1/0/0"), node("0/2", "Clear"))
        assertEquals("Search Apps & Games", typed.hint())
        assertTrue("Enter only looks something up", SearchBar.looksUp(typed, typed.first { it.editable }))
        assertEquals("on every later look too", "Search Apps & Games", hints.look(box("Firefox focus")).hint())
    }

    @Test fun whatSomebodyTypedIsNeverTakenForTheAppsWords() {
        val hints = BoxHints()
        assertEquals("never seen empty", "", hints.look(box("Search for me"), words("Search for me")).hint())
        assertEquals("a web page draws typed text inside the box", "", BoxHints().look(node("0/1", type = "android.webkit.WebView"), box(""), words("Search for me")).hint())
        assertEquals("two texts: not one question", "", BoxHints().look(box(""), words("Search"), words("Anna", "0/1/0/1")).hint())
        assertEquals("", BoxHints().look(box("", password = true), words("Search")).hint())
    }

    @Test fun anotherBoxDoesNotInheritTheWords() {
        fun seen() = BoxHints().also { it.look(box(""), words("Search chats")) }
        assertEquals("the message box further down", "", seen().look(box("See you at eight", top = 2100)).hint())
        assertEquals("another place in the page", "", seen().look(box("See you at eight", path = "0/3/0")).hint())
        assertEquals("another window", "", seen().look(box("See you at eight").copy(windowId = 8)).hint())
        val left = seen(); left.look(node("0/9", "A chat"))
        assertEquals("the page was away in between", "", left.look(box("See you at eight")).hint())
        val other = seen(); assertEquals("Message", other.look(box(""), words("Message")).hint())
        val message = other.look(box("See you at eight"))
        assertEquals("Message", message.hint())
        assertFalse("a message still asks the owner", SearchBar.looksUp(message, message.first { it.editable }))
        val emptied = seen(); emptied.look(box(""))
        assertEquals("empty and silent: nothing is known any more", "", emptied.look(box("See you at eight")).hint())
    }

    @Test fun theAppsOwnNameStays() {
        val named = box("").copy(hint = "Search or send a message")
        assertEquals("Search or send a message", BoxHints().look(named, words("Search")).hint())
    }
}
