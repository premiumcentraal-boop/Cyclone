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
        val far = node("Submit", top = 1800, bottom = 1920)
        assertFalse("a button at the bottom of the page", SearchBar.owns(listOf(bar, far), far))
        listOf("Send", "Delete", "Delete all", "Pay", "Submit order", "Post").forEach { word ->
            val button = node(word)
            assertFalse(word, SearchBar.owns(listOf(bar, button), button))
        }
        val code = node("javascript:go(1)", "any.browser:id/url_bar", editable = true)
        assertFalse("a program is no address", SearchBar.owns(listOf(code, submit), submit))
        assertFalse(SearchBar.runsCode("how does javascript: work"))
    }

    @Test fun theCrossOnAQuestionIsTheOwnersNo() {
        assertTrue(OverlayChromeMachine.saysNo(OverlayUserAction.EXIT, OverlayChromeState.GATE, null))
        assertFalse(OverlayChromeMachine.saysNo(OverlayUserAction.GATE_CONFIRM, OverlayChromeState.GATE, null))
        assertFalse(OverlayChromeMachine.saysNo(OverlayUserAction.EXIT, OverlayChromeState.WORKING, null))
        assertFalse("a late tap on another task's card", OverlayChromeMachine.saysNo(OverlayUserAction.EXIT, OverlayChromeState.GATE, "other"))
    }
}
