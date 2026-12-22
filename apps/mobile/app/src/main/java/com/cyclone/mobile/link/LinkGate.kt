package com.cyclone.mobile.link

import com.cyclone.mobile.gateway.GatewayProtocol
import org.json.JSONObject

/** What may come in over Wi-Fi. Narrower than USB: pairing needs the cable, and everything that isn't a read is numbered. */
internal object LinkGate {
    /** The signed session handshake. It carries its own proof and changes nothing by itself. */
    private val handshake = setOf("trust.negotiate", "trust.session.begin", "trust.session.complete")

    /** Null: let it through. Otherwise the refusal. [trustOf] names the PC a session belongs to. */
    fun refusal(line: String, trustId: String, trustOf: (String) -> String?): String? {
        val json = runCatching { JSONObject(line) }.getOrNull() ?: return LinkLedger.refuse("", "INVALID_JSON", "Request must be one JSON object.")
        val id = json.optString("id")
        val op = json.optString("op")
        if (op in handshake) return null
        if (op in GatewayProtocol.unauthenticatedOperations || op.startsWith("telepathic.")) {
            return LinkLedger.refuse(id, "LINK_USB_ONLY", "Pairing needs the USB cable.")
        }
        if (trustOf(json.optString("auth")) != trustId) {
            return LinkLedger.refuse(id, "AUTH_REJECTED", "Trusted session is invalid, expired or revoked")
        }
        if (op != LinkBlobs.OP && op !in GatewayProtocol.legacyReadOnlyOperations && json.optJSONObject("link") == null) {
            return LinkLedger.refuse(id, "LINK_INVALID", "This request is not numbered.")
        }
        return null
    }
}
