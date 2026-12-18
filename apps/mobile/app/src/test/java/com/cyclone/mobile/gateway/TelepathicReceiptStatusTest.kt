package com.cyclone.mobile.gateway

import com.cyclone.mobile.ai.TelepathicRunSummaryState
import org.junit.Assert.*
import org.junit.Test

class TelepathicReceiptStatusTest {
    @Test fun liveOrUnknownStatesNeverBecomeStopped() {
        for (status in listOf("PAUSED", "PAUSING", "WAITING", "RUNNING", "SUSPENDED", "INTERRUPTED", "unknown", "")) {
            assertNull(status, TelepathicRunSummaryState.fromTrace(status))
        }
    }

    @Test fun terminalNumbersRemainCompatible() {
        assertEquals(2, TelepathicRunSummaryState.fromTrace("COMPLETED"))
        assertEquals(3, TelepathicRunSummaryState.fromTrace("FAILED"))
        assertEquals(4, TelepathicRunSummaryState.fromTrace("CANCELLED"))
        assertEquals(4, TelepathicRunSummaryState.fromTrace("STOPPED"))
    }

    @Test fun linkCopyDoesNotClaimAWorkbenchIsOnline() {
        val states = DistanceConnectionCondition.entries.map { DistanceConnectionStatus(condition=it) }
        assertEquals(5, states.map { it.headline() }.distinct().size)
        assertTrue(states.first { it.condition == DistanceConnectionCondition.SAVED }.headline().contains("awaiting first sync"))
        assertTrue(states.first { it.condition == DistanceConnectionCondition.RELAY_REACHABLE }.headline().contains("awaiting first sync"))
        assertTrue(states.none { it.headline().contains("Workbench online", ignoreCase=true) })
        val last = DistanceConnectionStatus(condition=DistanceConnectionCondition.RELAY_REACHABLE, lastVerifiedAtMs=123L)
        val offline = last.copy(condition=DistanceConnectionCondition.UNREACHABLE)
        assertEquals("Relay unreachable", offline.headline())
        assertEquals(123L, offline.lastVerifiedAtMs)
    }
}
