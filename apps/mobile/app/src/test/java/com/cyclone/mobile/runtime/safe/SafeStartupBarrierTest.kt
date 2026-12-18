package com.cyclone.mobile.runtime.safe

import org.junit.Assert.*
import org.junit.Test

class SafeStartupBarrierTest {
    @Test fun configuredRecoveryHoldsDeferredWorkUntilComplete() {
        val gate = SafeStartupBarrier()
        var released = 0
        assertTrue(gate.blocked)
        gate.whenReady { released++ }
        gate.initialize(restoreRequired = true)
        gate.whenReady { released++ }
        assertEquals(0, released)
        gate.complete()
        gate.complete()
        assertFalse(gate.blocked)
        assertEquals(2, released)
    }

    @Test fun normalStartupReleasesPreviouslyQueuedAndLaterWorkOnce() {
        val gate = SafeStartupBarrier()
        val calls = mutableListOf<String>()
        gate.whenReady { calls += "queued" }
        gate.initialize(restoreRequired = false)
        gate.whenReady { calls += "after" }
        assertEquals(listOf("queued", "after"), calls)
    }

    @Test fun initializingRecoveryWhenPreviouslyReadyReclosesGateAndDrainsOnlyOnCompletion() {
        val gate = SafeStartupBarrier()
        gate.initialize(restoreRequired = false)
        assertFalse(gate.blocked)
        gate.initialize(restoreRequired = true)
        var released = false
        gate.whenReady { released = true }
        assertTrue(gate.blocked)
        assertFalse(released)
        gate.complete()
        assertTrue(released)
    }

    @Test fun failedOptionalCallbackCannotBlockOtherStartupConsumers() {
        val gate = SafeStartupBarrier()
        var released = false
        gate.whenReady { error("optional consumer failed") }
        gate.whenReady { released = true }
        gate.complete()
        assertFalse(gate.blocked)
        assertTrue(released)
    }
}
