package com.cyclone.mobile.gesture

import com.cyclone.mobile.gesture.SidewaysLine.Choice
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SidewaysLineTest {
    private fun node(top: Int, bottom: Int, kind: String = "android.widget.LinearLayout", clickable: Boolean = false, scrollable: Boolean = false,
        text: String = "", left: Int = 0, right: Int = 1080, actions: List<String> = emptyList()) = JSONObject().put("class", kind)
        .put("clickable", clickable).put("scrollable", scrollable).put("enabled", true).put("visibleToUser", true).put("text", text)
        .put("actions", JSONArray(actions)).put("bounds", JSONObject().put("left", left).put("top", top).put("right", right).put("bottom", bottom))
    private fun choose(vararg n: JSONObject) = SidewaysLine.choose(JSONArray(n.toList()), 0, 360, 1080, 2040)
    private val list = node(200, 2300, "androidx.recyclerview.widget.RecyclerView", scrollable = true)
    private val rows = (0..9).map { node(200 + it * 210, 410 + it * 210, clickable = true, text = "") }
    private val names = (0..9).map { node(250 + it * 210, 300 + it * 210, "android.widget.TextView", text = "Row $it", left = 200, right = 600) }

    @Test fun `a list of settings is never pressed by a sideways swipe`() {
        assertEquals(Choice.Presses("Row 4"), choose(list, *rows.toTypedArray(), *names.toTypedArray()))
    }

    @Test fun `it goes to what slides, or else between the rows`() {
        val carousel = node(410, 830, "androidx.recyclerview.widget.RecyclerView", scrollable = true)
        val at = choose(list, *rows.toTypedArray(), carousel) as Choice.At
        assertTrue(at.y in 450..790)
        val gap = choose(list, *rows.filterIndexed { i, _ -> i != 6 }.toTypedArray()) as Choice.At
        assertTrue("${gap.y}", gap.y in 1500..1630)
        // A search bar in that gap that names only its words as the button is not free.
        assertTrue(choose(list, *rows.filterIndexed { i, _ -> i != 6 }.toTypedArray(),
            node(1530, 1600, "android.widget.TextView", clickable = true, left = 200, right = 553)) is Choice.Presses)
    }

    @Test fun `boards, pages, tabs, web pages and big cards keep their swipe`() {
        assertEquals(Choice.Keep, choose(node(0, 2400)))
        assertEquals(Choice.Keep, choose(list, *rows.toTypedArray(), node(200, 2300, "androidx.viewpager.widget.ViewPager")))
        assertEquals(Choice.Keep, choose(*rows.toTypedArray(), node(200, 2300, "android.webkit.WebView")))
        assertEquals(Choice.Keep, choose(*rows.toTypedArray(), node(200, 2300, "android.view.View", actions = listOf("ACTION_16908360"))))
        assertEquals("a card to swipe away", Choice.Keep, choose(node(500, 1900, clickable = true)))
        // Small buttons side by side: the finger leaves the one it started on.
        assertEquals(Choice.Keep, choose(node(1100, 1300, clickable = true, right = 540), node(1100, 1300, clickable = true, left = 540)))
        assertEquals(Choice.Keep, SidewaysLine.choose(null, 0, 360, 1080, 2040))
    }
}
