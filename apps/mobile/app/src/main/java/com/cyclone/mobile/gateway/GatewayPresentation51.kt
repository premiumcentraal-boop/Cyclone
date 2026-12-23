package com.cyclone.mobile.gateway

/** Visible connection state only. The UI never infers trust from an attached USB cable. */
internal enum class GatewayViewPhase {
    OFF, READY, REVIEW, QR_REVIEW, ALLOWED, PAIRED, CONNECTED, REJECTED, EXPIRED, UNAVAILABLE, REVOKED, REPAIR, BRIDGE,
}

internal data class GatewayFacts51(
    val enabled: Boolean, val listening: Boolean, val control: Boolean, val needsRepair: Boolean,
    val transport: Boolean, val sessions: Int, val trust: String, val paired: Int, val failed: Boolean,
)

internal data class GatewayReview51(
    val label: String, val matchingDigits: String?, val expiresAt: Long, val legacy: Boolean = false,
)

internal data class GatewayPage51(
    val phase: GatewayViewPhase, val title: String, val detail: String,
    val badge: String, val attention: Boolean = false,
)

internal object GatewayPresentation51 {
    fun state(f: GatewayFacts51, review: GatewayReview51?, event: GatewayViewPhase?): GatewayPage51 {
        // Pending permission comes first; an old notice or a connected *different* PC never hides it.
        val phase = when {
            review != null -> if (review.legacy) GatewayViewPhase.QR_REVIEW else GatewayViewPhase.REVIEW
            event == GatewayViewPhase.UNAVAILABLE || event == GatewayViewPhase.EXPIRED || event == GatewayViewPhase.REJECTED -> event
            f.enabled && f.transport && f.sessions > 0 && f.paired > 0 -> GatewayViewPhase.CONNECTED
            !f.enabled && event == null -> GatewayViewPhase.OFF
            f.trust == "REJECTED" -> GatewayViewPhase.REJECTED
            f.trust == "REVOKED" && f.paired == 0 -> GatewayViewPhase.REVOKED
            f.trust == "DEGRADED" || f.failed -> GatewayViewPhase.BRIDGE
            event == GatewayViewPhase.ALLOWED && f.paired == 0 -> GatewayViewPhase.ALLOWED
            !f.enabled -> GatewayViewPhase.OFF
            !f.listening -> GatewayViewPhase.BRIDGE
            !f.control -> GatewayViewPhase.REPAIR
            f.paired > 0 -> GatewayViewPhase.PAIRED
            else -> GatewayViewPhase.READY
        }
        return when (phase) {
            GatewayViewPhase.OFF -> GatewayPage51(phase, "Gateway is off", "Turn it on when you want to connect this phone to Workbench.", "Off")
            GatewayViewPhase.READY -> GatewayPage51(phase, "Ready to pair", "Connect USB, then select this phone in Workbench → Devices → Manage phones.", "Not paired")
            GatewayViewPhase.REVIEW -> GatewayPage51(phase, "Pair this PC?", "Compare the six digits on this phone and your PC. Allow only if they match.", "Needs you", true)
            GatewayViewPhase.QR_REVIEW -> GatewayPage51(phase, "Allow QR pairing?", "Only allow if you just requested fallback pairing on your own PC. This is not a six-digit match.", "Legacy QR", true)
            GatewayViewPhase.ALLOWED -> GatewayPage51(phase, "Permission given", "Return to Workbench. The PC must still finish connecting.", "Waiting for PC")
            GatewayViewPhase.PAIRED -> GatewayPage51(phase, "Paired, not connected", "Reconnect USB and open this phone in Workbench. An existing pairing does not need another code.", "Offline")
            GatewayViewPhase.CONNECTED -> GatewayPage51(phase, "PC connected", "Your PC can reach this phone until you disconnect. It stays paired.", "Connected")
            GatewayViewPhase.REJECTED -> GatewayPage51(phase, "Pairing denied", "This request was not allowed. To try again, start a new request in Workbench.", "Denied")
            GatewayViewPhase.UNAVAILABLE -> GatewayPage51(phase, "No active request", "This request is invalid or no longer active. Start a fresh request in Workbench.", "Not available")
            GatewayViewPhase.EXPIRED -> GatewayPage51(phase, "Request expired", "This request is no longer available. Ask for a new one in Workbench.", "Expired")
            GatewayViewPhase.REVOKED -> GatewayPage51(phase, "Access removed", "The old pairing is no longer valid. To reconnect, start a new pairing in Workbench.", "Revoked")
            GatewayViewPhase.REPAIR -> GatewayPage51(phase, if (f.needsRepair) "Phone control needs repair" else "Set up phone control", "Open Android Accessibility and check Cyclone before using phone control.", "Needs setup", true)
            GatewayViewPhase.BRIDGE -> GatewayPage51(phase, "Check connection", "Check USB and Workbench, then check the connection again.", "Not ready", true)
        }
    }
}
