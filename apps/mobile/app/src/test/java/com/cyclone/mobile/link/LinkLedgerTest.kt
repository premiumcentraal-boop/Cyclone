package com.cyclone.mobile.link

import com.cyclone.link.*
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class LinkLedgerTest {
    private var now = 100_000L
    private var allowed = true
    private val runs = AtomicInteger(0)
    private var work: () -> Unit = {}
    private val ledger = LinkLedger("Cyclone", "boot-1", { now }, { allowed }) { line ->
        work()
        JSONObject().put("id", JSONObject(line).optString("id")).put("ok", true).put("result", JSONObject().put("run", runs.incrementAndGet())).toString()
    }

    private fun line(n: Long, by: Long = now + 10_000, boot: String = "boot-1", op: String = "action.execute") = JSONObject()
        .put("id", "r$n").put("op", op).put("auth", "session").put("args", JSONObject())
        .put("link", JSONObject().put("epoch", "e".repeat(22)).put("n", n).put("boot", boot).put("by", by)).toString()

    private fun code(answer: String) = JSONObject(answer).optJSONObject("error")?.optString("code")

    @Test
    fun theSameRequestTwiceRunsOnceAndGetsTheFirstAnswer() {
        val request = line(1)
        val first = ledger.handle(request)
        now += 60_000  // long past its limit: the answer is still the first one, not "too late"
        assertEquals(first, ledger.handle(request))
        assertEquals(1, runs.get())
    }

    @Test
    fun aRepeatWhileTheFirstStillRunsWaitsForIt() {
        val started = CountDownLatch(1); val finish = CountDownLatch(1)
        work = { started.countDown(); finish.await() }
        val pool = Executors.newFixedThreadPool(2)
        val request = line(1)
        val first = pool.submit<String> { ledger.handle(request) }
        started.await()
        val second = pool.submit<String> { ledger.handle(request) }
        Thread.sleep(50)
        finish.countDown()
        assertEquals(first.get(), second.get())
        assertEquals(1, runs.get())
        pool.shutdown()
    }

    @Test
    fun aLateActionIsRefusedAndNotRun() {
        val request = line(1)
        now += 10_001
        assertEquals("LINK_TOO_LATE", code(ledger.handle(request)))
        assertEquals("LINK_INVALID", code(ledger.handle(line(2, by = now + 60_000))))
        assertEquals(0, runs.get())
    }

    @Test
    fun aRequestFromBeforeARestartIsRefused() {
        assertEquals("LINK_RESTARTED", code(ledger.handle(line(1, boot = "boot-0"))))
        assertEquals(0, runs.get())
    }

    @Test
    fun aReusedNumberAndARevokedSessionGetNoAnswer() {
        ledger.handle(line(1))
        assertEquals("LINK_INVALID", code(ledger.handle(line(1, op = "manual.execute"))))
        allowed = false
        assertEquals("AUTH_REJECTED", code(ledger.handle(line(1))))
        assertEquals(1, runs.get())
    }

    @Test
    fun forgettingOldRequestsNeverLetsOneRunAgain() {
        val early = line(0)
        ledger.handle(early)
        for (n in 1L..400L) ledger.handle(line(n))
        ledger.handle(early)
        assertEquals("still inside its time limit, so still remembered", 401, runs.get())
        now += 10_001
        for (n in 401L..900L) ledger.handle(line(n))
        val before = runs.get()
        assertTrue(code(ledger.handle(early)) in setOf("LINK_TOO_LATE", null))
        assertEquals(before, runs.get())
    }

    @Test
    fun anOlderPcWithoutNumbersWorksAsBefore() {
        val plain = JSONObject().put("id", "x").put("op", "bridge.status").put("auth", "session").toString()
        ledger.handle(plain); ledger.handle(plain)
        assertEquals(2, runs.get())
    }
}
