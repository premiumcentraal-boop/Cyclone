package com.cyclone.mobile.mind.mission

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class RunWorkFenceTest {
    @Test fun delayedDispatchShowsPausingUntilItReturnsAndCannotStartAnother() {
        val fence = RunWorkFence()
        val began = CountDownLatch(1)
        val release = CountDownLatch(1)
        val drained = CountDownLatch(1)
        val old = fence.generation()
        fence.onDrained = { drained.countDown() }
        val worker = thread {
            checkNotNull(fence.begin(old)).use {
                began.countDown()
                check(release.await(3, TimeUnit.SECONDS))
            }
        }
        try {
            assertTrue(began.await(3, TimeUnit.SECONDS))
            assertTrue(fence.pause())
            assertEquals(RunWorkFence.Phase.PAUSING, fence.snapshot().phase)
            assertFalse(fence.resume())
            assertNull(fence.begin(old))
            assertNull(fence.begin())
        } finally { release.countDown(); worker.join(3000) }
        assertTrue(drained.await(3, TimeUnit.SECONDS))
        assertEquals(RunWorkFence.Phase.PAUSED, fence.snapshot().phase)
        assertTrue(fence.resume())
        assertNull(fence.withGeneration(old) { fence.begin() })
        checkNotNull(fence.begin()).close()
    }

    @Test fun platformCallbackOutlivesTheCallingToolAndAnUnknownStrokeDoesNotAuthorizeAnother() {
        val fence = RunWorkFence()
        val version = fence.generation()
        val active = fence.withGeneration(version) { checkNotNull(RunWorkFence.beginAndroidStroke()) }
        assertTrue(fence.pause())
        assertEquals(RunWorkFence.Phase.PAUSING, fence.snapshot().phase)
        active.unconfirmed()
        assertTrue(fence.uncertainInput)
        assertFalse(fence.resume())
        active.close()
        assertEquals(RunWorkFence.Phase.PAUSED, fence.snapshot().phase)
        assertNull(fence.begin())
    }

    @Test fun oneMissedAnswerIsNoReasonToEndATaskAndTwoInARowAre() {
        val fence = RunWorkFence()
        fun stroke() = fence.withGeneration(fence.generation()) { checkNotNull(RunWorkFence.beginAndroidStroke()) }
        val lost = stroke()
        lost.unanswered()
        assertFalse(fence.uncertainInput)
        lost.answered() // too late to count for anything
        assertTrue(fence.permits())
        // Nothing is still under way: Pause and Resume work as always.
        assertTrue(fence.pause()); assertEquals(RunWorkFence.Phase.PAUSED, fence.snapshot().phase); assertTrue(fence.resume())
        stroke().answered()
        stroke().unanswered()
        assertFalse("an answer in between starts the count again", fence.uncertainInput)
        stroke().unanswered()
        assertTrue(fence.uncertainInput)
        assertNull(fence.begin())
    }

    @Test fun stopRetiresOnlyItsOwnRunAndNeverResumes() {
        val a = RunWorkFence()
        val b = RunWorkFence()
        val settled = AtomicInteger()
        a.onDrained = { settled.incrementAndGet() }
        val stroke = checkNotNull(a.begin())
        assertTrue(a.stop())
        assertEquals(RunWorkFence.Phase.STOPPING, a.snapshot().phase)
        assertFalse(a.resume())
        assertNull(a.begin())
        checkNotNull(b.begin()).close()
        stroke.close()
        stroke.close()
        assertEquals(1, settled.get())
        assertEquals(RunWorkFence.Phase.STOPPED, a.snapshot().phase)
        assertTrue(a.finish())
        assertFalse(a.stop())
        assertFalse(a.pause())
        assertNull(a.begin())
    }
}
