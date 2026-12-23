package com.cyclone.mobile.places

import com.cyclone.mobile.gateway.GatewayPrivacy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ChromeAddressPrivacyTest {
    @Test fun addressBarTextAndDescriptionNeverLeaveAsFullUrl() {
        val url = "https://example.com/private?token=topsecret#part"
        val node = JSONObject()
            .put("resourceId", "com.android.chrome:id/url_bar")
            .put("text", url)
            .put("contentDescription", url)
            .put("editable", false)
        val safe = GatewayPrivacy.sanitizeAccessibilitySnapshot(
            JSONObject().put("nodes", JSONArray().put(node)),
        )
        val browserNode = safe.getJSONArray("nodes").getJSONObject(0)
        assertEquals("<redacted>", browserNode.getString("text"))
        assertEquals("<redacted>", browserNode.getString("contentDescription"))
        assertFalse(safe.toString().contains("topsecret"))
        assertFalse((GatewayPrivacy.sanitizeDeep(node) as JSONObject).toString().contains("topsecret"))
    }

    @Test fun aTextBoxMaySayWhatItAsksForButNeverInAHiddenOne() {
        fun clean(node: JSONObject) = GatewayPrivacy.sanitizeAccessibilitySnapshot(JSONObject().put("nodes", JSONArray().put(node))).getJSONArray("nodes").getJSONObject(0)
        val box = JSONObject().put("editable", true).put("text", "what I typed").put("hint", "Find something")
        assertEquals("Find something", clean(box).getString("hint"))
        assertEquals("<redacted>", clean(box).getString("text"))
        assertFalse(clean(JSONObject(box.toString()).put("password", true)).has("hint"))
        assertFalse(clean(JSONObject(box.toString()).put("resourceId", "com.android.chrome:id/url_bar")).has("hint"))
    }

    @Test fun aHiddenTextIsNobodysName() {
        fun label(node: JSONObject) = com.cyclone.mobile.applearner.ScreenSemanticizer.fromSnapshot("com.shop",
            JSONObject().put("nodes", JSONArray().put(node.put("editable", true).put("role", "textbox")))).actions.single().label
        assertEquals("Find something", label(JSONObject().put("text", "<redacted>").put("hint", "Find something")))
        assertFalse(label(JSONObject().put("text", "<redacted>").put("resourceId", "app:id/search_box")).contains("redacted"))
    }
}
