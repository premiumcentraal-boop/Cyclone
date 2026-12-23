package com.cyclone.mobile.link

import com.cyclone.link.*
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkGateTest {
    private fun check(op: String, auth: String = "mine", numbered: Boolean = false): String? {
        val line = JSONObject().put("id", "1").put("op", op).put("auth", auth)
        if (numbered) line.put("link", JSONObject())
        return PhoneLinkRuntime.gate.refusal(line.toString(), "trust-1") { mapOf("mine" to "trust-1", "other" to "trust-2")[it] }
            ?.let { JSONObject(it).getJSONObject("error").getString("code") }
    }

    @Test
    fun pairingStaysOnTheCable() {
        for (op in listOf("trust.begin", "trust.complete", "pair.begin", "pair.complete", "pair.qr.complete", "telepathic.usb.begin"))
            assertEquals(op, "LINK_USB_ONLY", check(op, auth = ""))
        assertNull(check("trust.session.begin", auth = ""))
    }

    @Test
    fun aSessionOfAnotherPcIsRefused() {
        assertEquals("AUTH_REJECTED", check("bridge.status", auth = "other"))
        assertEquals("AUTH_REJECTED", check("bridge.status", auth = "gone"))
        assertNull(check("bridge.status"))
        assertNull(check("link.blob"))
        assertEquals("AUTH_REJECTED", check("link.blob", auth = "other"))
    }

    @Test
    fun anythingThatIsNotAReadMustBeNumbered() {
        assertEquals("LINK_INVALID", check("action.execute"))
        assertEquals("LINK_INVALID", check("an.operation.added.later"))
        assertNull(check("action.execute", numbered = true))
    }
}
