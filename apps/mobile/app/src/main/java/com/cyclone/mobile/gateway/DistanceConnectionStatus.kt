package com.cyclone.mobile.gateway

/** Route reachability is never proof a Workbench is online; only an exact end-to-end ACK verifies a sync. */
internal enum class DistanceConnectionCondition { OFF, SAVED, RELAY_REACHABLE, UNREACHABLE, REVOKED }

internal data class DistanceConnectionStatus(
    val sid: String? = null,
    val condition: DistanceConnectionCondition = DistanceConnectionCondition.OFF,
    val lastVerifiedAtMs: Long? = null,
) {
    fun headline(): String = when (condition) {
        DistanceConnectionCondition.OFF -> "Summary sync off"
        DistanceConnectionCondition.SAVED -> if (lastVerifiedAtMs != null) "Saved pairing" else "Saved pairing · awaiting first sync"
        DistanceConnectionCondition.RELAY_REACHABLE -> if (lastVerifiedAtMs != null) "Relay reachable" else "Relay reachable · awaiting first sync"
        DistanceConnectionCondition.UNREACHABLE -> "Relay unreachable"
        DistanceConnectionCondition.REVOKED -> "Workbench revoked this pairing"
    }
}
