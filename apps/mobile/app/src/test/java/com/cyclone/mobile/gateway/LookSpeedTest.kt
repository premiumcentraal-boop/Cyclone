package com.cyclone.mobile.gateway

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.Locale
import kotlin.random.Random

/** Driver 9.2 made a look faster. It must still see exactly what it saw before. */
class LookSpeedTest {
    private val names = listOf("", "Open", "open ", "OPEN!", "Shop — now", "Één plaatje", "İstanbul", "Search or type URL", "42", "  ", "日本", "Open\nmenu")
    private val roles = listOf("", "button", "Button", "text", "generic", "row", "image", "textbox")

    private fun node(r: Random, i: Int) = JSONObject().put("id", "n$i").put("text", names[r.nextInt(names.size)])
        .put("contentDescription", names[r.nextInt(names.size)]).put("resourceId", listOf("", "app:id/open", "app:id/list")[r.nextInt(3)])
        .put("role", roles[r.nextInt(roles.size)]).put("clickable", r.nextInt(3) == 0)
        .put("actions", if (r.nextInt(4) == 0) JSONArray().put("ACTION_FOCUS").put("ACTION_CLICK") else JSONArray())

    // The matching as it was before 9.2, kept here to compare with.
    private fun oldNormalize(value: String) = value.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), " ").trim()
    private fun oldBest(selector: JSONObject, nodes: JSONArray): JSONObject? {
        var best: JSONObject? = null
        var bestScore = -1
        for (index in 0 until nodes.length()) {
            val node = nodes.optJSONObject(index) ?: continue
            var score = 0
            val resource = selector.optString("resourceId"); val text = selector.optString("text")
            val description = selector.optString("contentDescription"); val role = selector.optString("role")
            if (resource.isNotBlank()) score += if (resource == node.optString("resourceId")) 8 else -5
            if (text.isNotBlank()) {
                val wanted = oldNormalize(text)
                if (wanted == oldNormalize(node.optString("text")) || wanted == oldNormalize(node.optString("contentDescription"))) score += 5
            }
            if (description.isNotBlank()) score += if (oldNormalize(description) == oldNormalize(node.optString("contentDescription"))) 5 else 0
            if (role.isNotBlank() && role.equals(node.optString("role"), ignoreCase = true)) score += 2
            var hasClick = node.optBoolean("clickable")
            node.optJSONArray("actions")?.let { a -> for (i in 0 until a.length()) if (a.optString(i) == "ACTION_CLICK") hasClick = true }
            val nodeRole = node.optString("role").lowercase(Locale.US)
            if (hasClick || nodeRole in setOf("button", "tab", "row", "textbox", "switch", "checkbox")) score += 6
            if (!hasClick && nodeRole in setOf("text", "generic")) score -= 4
            if (score > bestScore) { bestScore = score; best = node }
        }
        return best?.takeIf { bestScore > 0 }
    }

    @Test fun everyControlStillFindsTheSameItem() {
        val r = Random(92)
        repeat(40) {
            val nodes = JSONArray((0 until 60).map { node(r, it) })
            val match = ScreenMatch(nodes)
            repeat(40) {
                val wanted = node(r, 0).also { n -> n.remove("id") }
                assertSame(wanted.toString(), oldBest(wanted, nodes), match.best(wanted))
            }
        }
    }

    @Test fun wordsAreCleanedTheSameWay() {
        val r = Random(9)
        val letters = "aZ09 .,-_!ÉİßŞ日\n\t'\"/"
        repeat(3_000) {
            val text = (0 until r.nextInt(14)).map { letters[r.nextInt(letters.length)] }.joinToString("")
            assertEquals(text, oldNormalize(text), ScreenMatch.words(text))
        }
        names.forEach { assertEquals(it, oldNormalize(it), ScreenMatch.words(it)) }
    }

    @Test fun aNameThatOnlyContainsPinIsNotASecretAndARealPinStillIs() {
        listOf("pin", "PIN", "app:id/pin", "pin_code", "pinCode", "pincode", "pinEntry", "pin_entry", "userPin", "pin-field", "login_pin", "pinpad",
            "pinInput", "pin1", "enter_pin_here", "pinEditText", "pinKeypad", "pinGrid", "pinNumber", "pinCheck", "pinLockView", "accesspin", "pinDots").forEach { assertTrue(it, hidden(it)) }
        listOf("shopping", "Pinterest", "spinner", "app:id/shopping_button", "pinned_tabs", "opinion", "mapping", "typing", "shoppingButton", "pinch_zoom", "pinkTheme", "pinning").forEach { assertFalse(it, hidden(it)) }
        listOf("password", "app:id/passcode", "otp_field", "cvv").forEach { assertTrue(it, hidden(it)) }
    }

    private fun hidden(resource: String): Boolean {
        val snapshot = JSONObject().put("nodes", JSONArray().put(JSONObject().put("id", "n1").put("resourceId", resource).put("text", "Visible words").put("role", "button")))
        return GatewayPrivacy.sanitizeAccessibilitySnapshot(snapshot).getJSONArray("nodes").getJSONObject(0).optString("text") != "Visible words"
    }

    @Test fun cleaningALookNeverChangesTheOriginal() {
        val snapshot = JSONObject().put("package", "app").put("nodes", JSONArray().put(JSONObject().put("id", "n1").put("resourceId", "app:id/pin").put("text", "1234")
            .put("bounds", JSONObject().put("left", 1))))
        val before = snapshot.toString()
        GatewayPrivacy.sanitizeAccessibilitySnapshot(snapshot)
        assertEquals(before, snapshot.toString())
    }
}
