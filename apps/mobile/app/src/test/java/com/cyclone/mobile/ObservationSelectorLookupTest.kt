package com.cyclone.mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ObservationSelectorLookupTest {
    private fun box(id: String, depth: Int, top: Int, words: String, resourceId: String = "", hint: String = "") = UiNodeSnapshot(id, "0/$id", null, emptyList(), depth, 1,
        "android.widget.EditText", "textbox", words, "", resourceId, UiBounds(230, top, 780, top + 100), clickable = true, longClickable = false, editable = true,
        scrollable = false, enabled = true, selected = false, checked = false, checkable = false, focused = resourceId.isEmpty(), focusable = true, visibleToUser = true,
        hint = hint)

    private val bar = box("bar", 4, 150, "en.example.org", "com.browser:id/url_bar")
    private val search = box("search", 9, 322, "words", hint = "Search the shop")
    private val screen = UiSnapshot("com.browser", "", 1080, 2400, 1L, "f", "test", emptyList(), listOf(bar, search))

    private fun evidence(top: Int, resourceId: String = "") = JSONObject().put("bounds", JSONObject().put("left", 230).put("top", top).put("right", 780).put("bottom", top + 100))
        .put("editable", true).put("selector", JSONObject().put("text", ObservationSelectorLookup.HIDDEN).put("role", "textbox").put("clickable", true).put("editable", true)
            .apply { if (resourceId.isNotEmpty()) put("resourceId", resourceId) })

    private fun meant(evidence: JSONObject) = SelectorEngine.resolve(screen, ElementSelector.fromJson(
        ObservationSelectorLookup.withPlace(evidence.getJSONObject("selector"), evidence)), 1).first().node

    @Test fun aFilledBoxOfAPageIsNotTheBrowsersAddressBar() {
        val seen = evidence(322)
        assertEquals("without its place it is the address bar", "bar", SelectorEngine.resolve(screen, ElementSelector.fromJson(seen.getJSONObject("selector")), 1).first().node.id)
        assertEquals("search", meant(seen).id)
        assertEquals("bar", meant(evidence(150)).id)
        assertEquals(true, com.cyclone.mobile.policy.SearchBar.looksUp(screen.nodes, meant(seen)))
    }

    @Test fun aBoxWithANameOrReadableWordsNeedsNoPlace() {
        val named = evidence(150, "com.browser:id/url_bar")
        assertFalse(ObservationSelectorLookup.withPlace(named.getJSONObject("selector"), named).has("x"))
        val button = evidence(322).put("selector", JSONObject().put("text", "Search").put("role", "button"))
        assertFalse(ObservationSelectorLookup.withPlace(button.getJSONObject("selector"), button).has("x"))
    }
}
