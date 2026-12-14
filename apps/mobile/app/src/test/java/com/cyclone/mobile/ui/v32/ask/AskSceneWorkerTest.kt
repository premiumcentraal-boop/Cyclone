package com.cyclone.mobile.ui.v32.ask

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class AskSceneWorkerTest {
    @Test fun rapidPauseResumeQueuesOnlyTheNewestRequestAndFencesLateFrames() {
        val first = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val resumed = CountDownLatch(1)
        val publish = CountDownLatch(1)
        val starts = AtomicInteger()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val worker = AskSceneWorker<String> { session ->
            peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            try {
                if (starts.incrementAndGet() == 1) {
                    session.publish("original")
                    first.countDown()
                    // Model a native decoder that does not return on Thread.interrupt().
                    while (unblock.count != 0L) try { unblock.await() } catch (_: InterruptedException) {}
                    session.publish("stale")
                    error("late codec failure")
                } else {
                    check(session.still)
                    resumed.countDown()
                    publish.await()
                    session.publish("replacement")
                }
            } finally {
                active.decrementAndGet()
            }
        }
        try {
            worker.start(false)
            worker.start(false)
            assertTrue(first.await(3, TimeUnit.SECONDS))
            val returned = CountDownLatch(1)
            Thread {
                worker.stop()
                worker.start(false)
                worker.stop()
                worker.start(true)
                returned.countDown()
            }.start()
            // The caller must return before we let the old decoder finish.
            assertTrue(returned.await(3, TimeUnit.SECONDS))
            assertEquals(1, starts.get())
            unblock.countDown()
            assertTrue(resumed.await(3, TimeUnit.SECONDS))
            assertEquals("original", worker.frame)
            assertFalse(worker.failed)
            assertEquals(1, peak.get())
            assertEquals(2, starts.get())
        } finally {
            publish.countDown()
            unblock.countDown()
            worker.stop()
        }
    }

    @Test fun stillFrameNeedsNoPollingOrDuplicateDecode() = runBlocking {
        val starts = AtomicInteger()
        val worker = AskSceneWorker<String> { session ->
            starts.incrementAndGet()
            session.publish("still")
        }
        worker.start(true)
        withTimeout(3_000) { worker.awaitFrameOrFailure() }
        worker.start(true)
        assertEquals(1, starts.get())
        assertEquals("still", worker.frame)
        worker.stop()
    }

    @Test fun genuineFailureCompletesTheStillFrameWaitAndPreservesFallback() = runBlocking {
        val worker = AskSceneWorker<String> { error("decoder unavailable") }
        worker.start(true)
        withTimeout(3_000) { worker.awaitFrameOrFailure() }
        assertTrue(worker.failed)
        assertNull(worker.frame)
        worker.stop()
    }
}