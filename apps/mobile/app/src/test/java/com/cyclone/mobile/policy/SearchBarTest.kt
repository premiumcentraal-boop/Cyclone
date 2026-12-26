package com.cyclone.mobile.policy

import com.cyclone.mobile.UiBounds
import com.cyclone.mobile.UiNodeSnapshot
import com.cyclone.mobile.ui.overlay.ClickGateIntercept
import com.cyclone.mobile.ui.overlay.OverlayChromeMachine
import com.cyclone.mobile.ui.overlay.OverlayChromeState
import com.cyclone.mobile.ui.overlay.OverlayUserAction
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchBarTest {
    private var next = 0
    private fun node(label: String, id: String = "", editable: Boolean = false, top: Int = 100, bottom: Int = 220, hint: String = "", window: Int = 1): UiNodeSnapshot {
        val n = next++
        return UiNodeSnapshot("n$n", "0/$n", "0", emptyList(), 1, window, "android.view.View", if (editable) "textbox" else "button",
            if (editable) label else "", if (editable) "" else label, id, UiBounds(0, top, 200, bottom), clickable = true, longClickable = false,
            editable = editable, scrollable = false, enabled = true, selected = false, checked = false, checkable = false, focused = false,
            focusable = true, visibleToUser = true, hint = hint)
    }

    private val bar = node("example.org", "any.browser:id/url_bar", editable = true)

    @Test fun theArrowAndTheCrossOfASearchBarNeedNobody() {
        listOf("Submit", "Go", "Clear input", "Wissen").forEach { word ->
            val button = node(word, "x:id/delete_button")
            assertTrue(word, SearchBar.owns(listOf(bar, button), button))
            val asked = ClickGateIntercept.decide("phone.click", listOf(word, "delete_button"), OverlayChromeState.WORKING, useRuntimeApproval = false)
            val free = ClickGateIntercept.decide("phone.click", listOf(word, "delete_button"), OverlayChromeState.WORKING, useRuntimeApproval = false, onlySearches = true)
            assertTrue("only the bar makes the difference", !asked.performClick && free.performClick)
        }
        val hinted = node("", editable = true, hint = "Search the shop")
        val go = node("Go")
        assertTrue("a box is known by what it asks for too", SearchBar.owns(listOf(hinted, go), go))
    }

    @Test fun everythingElseKeepsAsking() {
        val submit = node("Submit")
        assertFalse("a form", SearchBar.owns(listOf(bar, node("Anna", "app:id/name", editable = true), submit), submit))
        assertFalse("a message that talks about finding", SearchBar.owns(listOf(node("can you find it", "app:id/entry", editable = true), submit), submit))
        listOf("app:id/email_address", "app:id/delivery_address", "app:id/profile_url", "app:id/find_friend").forEach { id ->
            assertFalse(id, SearchBar.owns(listOf(node("", id, editable = true), submit), submit))
        }
        listOf("any.browser:id/url_bar", "x:id/search_src_text", "x:id/addressbar", "x:id/mozac_browser_toolbar_url_view", "x:id/omnibox_text").forEach { id ->
            assertTrue(id, SearchBar.named(id))
        }
        val far = node("Submit", top = 1800, bottom = 1920)
        assertFalse("a button at the bottom of the page", SearchBar.owns(listOf(bar, far), far))
        listOf("Send", "Delete", "Delete all", "Pay", "Submit order", "Post").forEach { word ->
            val button = node(word)
            assertFalse(word, SearchBar.owns(listOf(bar, button), button))
        }
        val code = node("javascript:go(1)", "any.browser:id/url_bar", editable = true)
        assertFalse("a program is no address", SearchBar.owns(listOf(code, submit), submit))
        val cross = node("Clear input")
        assertTrue("emptying the bar is fine whatever it holds", SearchBar.owns(listOf(code, cross), cross))
        assertFalse(SearchBar.runsCode("how does javascript: work"))
        assertTrue(SearchBar.writesCode("javascript:go(1)"))
        listOf("data: meeting (10 am)", "javascript: the good parts (a book)", "javascript:").forEach { assertFalse(it, SearchBar.writesCode(it)) }
    }

    @Test fun enterInABoxThatSaysSearchLooksSomethingUp() {
        // A box in a web page has no name of its own; the browser's address bar stands above it.
        fun box(hint: String) = node("words", editable = true, hint = hint)
        listOf("Search Wikipedia", "Zoeken in de winkel", "Search or type URL", "Search messages").forEach { hint ->
            val one = box(hint)
            assertTrue(hint, SearchBar.looksUp(listOf(bar, one), one))
        }
        listOf("", "Message", "Aa", "Search or send a message", "Search, ask or chat", "Type to search or reply", "E-mail").forEach { hint ->
            val one = box(hint)
            assertFalse(hint, SearchBar.looksUp(listOf(bar, one), one))
        }
        val search = box("Search a city")
        assertFalse("beside another box it is a form", SearchBar.looksUp(listOf(bar, search, node("Anna", editable = true, hint = "Name")), search))
        assertFalse("what somebody typed says nothing", node("search for me", editable = true).let { SearchBar.looksUp(listOf(it), it) })
        val go = node("Go")
        assertTrue("the page's own arrow too, under the address bar", SearchBar.owns(listOf(bar, search, go), go))
        assertFalse(node("Send").let { SearchBar.owns(listOf(bar, search, it), it) })
    }

    /** The Pixel run of 26 December 2026: a page of results has the site's search on top and its own search box below. */
    @Test fun aSecondBoxElsewhereOnThePageDoesNotMakeASearchAForm() {
        fun at(path: String, editable: Boolean, hint: String = "", type: String = "android.view.View") =
            node("", editable = editable, hint = hint).copy(path = path, className = type)
        val part = at("0/2", false, type = "android.widget.SearchView")
        val search = at("0/2/0/0", true, "Search the site")
        val second = at("0/3/1/0", true)
        assertTrue(SearchBar.looksUp(listOf(bar, part, search, second), search))
        assertFalse("not marked off by the page: still a form", SearchBar.looksUp(listOf(bar, part.copy(className = "android.view.View"), search, second), search))
        assertFalse("a second box in the same part", SearchBar.looksUp(listOf(bar, part, search, at("0/2/0/1", true)), search))
        assertFalse("the box outside it is not that search", SearchBar.looksUp(listOf(bar, part, search, second), second))
        val chat = at("0/2/0/0", true, "Search or send a message")
        assertFalse("a box that takes messages too", SearchBar.looksUp(listOf(bar, part, chat), chat))
    }

    @Test fun theCrossOnAQuestionIsTheOwnersNo() {
        assertTrue(OverlayChromeMachine.saysNo(OverlayUserAction.EXIT, OverlayChromeState.GATE, null))
        assertFalse(OverlayChromeMachine.saysNo(OverlayUserAction.GATE_CONFIRM, OverlayChromeState.GATE, null))
        assertFalse(OverlayChromeMachine.saysNo(OverlayUserAction.EXIT, OverlayChromeState.WORKING, null))
        assertFalse("a late tap on another task's card", OverlayChromeMachine.saysNo(OverlayUserAction.EXIT, OverlayChromeState.GATE, "other"))
    }
}
