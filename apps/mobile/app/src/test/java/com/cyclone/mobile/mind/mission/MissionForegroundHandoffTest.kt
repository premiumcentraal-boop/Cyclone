package com.cyclone.mobile.mind.mission

import com.cyclone.mobile.mind.mission.MissionForegroundHandoff.Result
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Actual production gate + receipt ledger with a deterministic substitute for Android IPC. No
 * microphone, remote model, Android device, private goal, or elapsed-time sleep. */
class MissionForegroundHandoffTest {
    private class Host {
        val hand=MissionForegroundHandoff()
        val log=mutableListOf<String>()
        var obligations=0
        var live=true
        fun begin(id:String):MissionForegroundHandoff.Ticket {
            val t=hand.begin(id,60_000);obligations++;log+="accepted";return t
        }
        fun receive(t:MissionForegroundHandoff.Ticket,allowed:Boolean=true):MissionForegroundHandoff.Ticket? =
            hand.receive(t.sequence,{log+="promote";obligations--;allowed},{log+="delivered:"+it.taskId}) {
                log+="check";live
            }?.also {check(hand.acknowledge(it));log+="ready"}
        fun finish(t:MissionForegroundHandoff.Ticket){hand.finish(t);drain()}
        fun drain(){hand.ifDrained {check(obligations==0){"stopped while waiting for startForeground"};log+="stop"}}
    }

    @Test fun missingKeyDoesNotRequestServiceOrClaimPhone() {
        var requests=0;var phone=0
        val ex=assertThrows(IllegalArgumentException::class.java){
            MissionForegroundEntry.check(false,true,{false},{requests++;Result.READY}){phone++}
        }
        assertTrue(ex.message!!.contains("API key"));assertEquals(0,requests);assertEquals(0,phone)
    }
    @Test fun legacyOrderingTripsContractAndCorrectedSameOrderingDoesNot() {
        val old=Host();old.begin("a")
        assertThrows(IllegalStateException::class.java){check(old.obligations==0){"stopped while waiting for startForeground"}}
        val h=Host();val t=h.begin("a");h.finish(t)
        assertEquals(listOf("accepted"),h.log);assertEquals(Result.CANCELLED,t.await(0))
        assertNull(h.receive(t));h.drain()
        assertEquals(listOf("accepted","promote","delivered:a","stop"),h.log)
    }
    @Test fun terminalAndMissingCanonicalTaskStillPromoteBeforeCheckingOrStopping() {
        val h=Host();val t=h.begin("a");h.live=false
        assertNull(h.receive(t));assertEquals(Result.REFUSED,t.await(0));h.drain()
        assertEquals(listOf("accepted","promote","delivered:a","check","stop"),h.log)
    }
    @Test fun actualUnknownOrRedeliveredCommandAlwaysAcknowledgesAndroidButCannotBeginWork() {
        val h=MissionForegroundHandoff();val ordered=mutableListOf<String>()
        assertNull(h.receive(-1,{ordered+="promote";true},{fail("unknown run")}){fail("no ownership");false})
        h.ifDrained{ordered+="stop"};assertEquals(listOf("promote","stop"),ordered)
    }
    @Test fun declaredPromotionDeniedReturnsUsefulFailureNoProviderOrScreen() {
        val h=Host();val t=h.begin("a");assertNull(h.receive(t,false));assertEquals(Result.REFUSED,t.await(0))
        val ex=assertThrows(IllegalStateException::class.java){
            MissionForegroundEntry.check(true,true,{false},{t.result}){fail("must not take phone")}
        };assertTrue(ex.message!!.contains("Android"));h.drain()
    }
    @Test fun synchronousEnqueueRefusalHasNoPendingOSDebtAndCannotClaimPhone() {
        val h=MissionForegroundHandoff();val t=h.begin("a",10)
        h.enqueueRefused(t);assertEquals(Result.REFUSED,t.await(0));var drained=false;h.ifDrained{drained=true};assertTrue(drained)
    }
    @Test fun neverDeliveredTimesOutWithoutStoppingOutstandingAndroidStart() {
        val h=Host();val t=h.begin("a");assertEquals(Result.PENDING,t.await(0))
        assertEquals(Result.TIMED_OUT,h.hand.timeout(t));h.drain();assertFalse("stop" in h.log)
        assertNull(h.receive(t));h.drain();assertEquals("stop",h.log.last())
        assertTrue(MissionForegroundEntry.message(t.result).contains("in time"))
    }
    @Test fun twoRunsSameIdAndOutOfOrderCallbacksCannotFinishSuccessor() {
        val h=Host();val a=h.begin("a");val b=h.begin("a")
        assertEquals(Result.CANCELLED,a.await(0));assertSame(b,h.receive(b))
        assertNull(h.receive(a));h.finish(a);assertTrue(h.hand.isCurrent(b));assertFalse("stop" in h.log)
        h.finish(b);assertEquals("stop",h.log.last())
    }
    @Test fun stoppedOwnerDoesNotOpenScreenEvenIfServiceWasReadyInTheMeanwhile() {
        var stopped=false;var phone=0
        assertFalse(MissionForegroundEntry.check(true,true,{stopped},{stopped=true;Result.READY}){phone++})
        assertEquals(0,phone)
    }
    @Test fun notFrontDoesNotEnqueueAndAlreadyStoppedDoesNotEnqueue() {
        assertTrue(MissionForegroundEntry.check(true,false,{false},{error("enqueue")}){fail("phone")})
        assertFalse(MissionForegroundEntry.check(true,true,{true},{error("enqueue")}){fail("phone")})
    }
    @Test fun waitingWorkerCannotProceedUntilHostAcknowledgesItsExactGeneration() {
        val hand=MissionForegroundHandoff();val waiting=CountDownLatch(1);val done=CountDownLatch(1)
        val t=hand.begin("a",60_000);var phone=0
        val worker=thread {
            try {MissionForegroundEntry.check(true,true,{false},{waiting.countDown();t.await(2_000)}){phone++}}
            finally {done.countDown()}
        }
        assertTrue(waiting.await(1,TimeUnit.SECONDS));assertEquals(0,phone)
        val got=hand.receive(t.sequence,{true}){true}!!;assertEquals(Result.PENDING,t.result)
        assertTrue(hand.acknowledge(got));assertTrue(done.await(1,TimeUnit.SECONDS));worker.join();assertEquals(1,phone)
    }
    @Test fun oldEnqueueRejectionOrOwnerCancelCannotReleaseReadySuccessor() {
        val h=MissionForegroundHandoff();val a=h.begin("old",60_000);val b=h.begin("new",60_000)
        val current=h.receive(b.sequence,{true}){true}!!;h.acknowledge(current)
        h.enqueueRefused(a);h.cancelPending(a);h.cancelPending(b)
        assertTrue(h.isCurrent(b));assertEquals(Result.READY,b.await(0));var stopped=false
        h.ifDrained{stopped=true};assertFalse(stopped);h.finish(b);h.ifDrained{stopped=true};assertTrue(stopped)
    }

    @Test fun thrownLocalNotificationPreparationNeverCallsAndroidOrLeavesPendingDebt() {
        val h=MissionForegroundHandoff();val trace=mutableListOf<String>()
        val t=h.issue("a",1,{trace+="prepare";throw IllegalStateException("synthetic notice failure")},
            {fail("no Android call")},{stage,e->trace+=stage;assertTrue(e is IllegalStateException)})
        assertEquals(Result.REFUSED,t.await(0));h.ifDrained{trace+="clean"}
        assertEquals(listOf("prepare","notification preparation","clean"),trace)
    }
    @Test fun deniedBackgroundResumeFailsClosedAndSubsequentVisibleStartIsIndependent() {
        val h=MissionForegroundHandoff();val stages=mutableListOf<String>()
        val t=h.issue("resume",1,{},{throw SecurityException("synthetic OS restriction")},{stage,_->stages+=stage})
        assertEquals(listOf("Android enqueue"),stages);assertEquals(Result.REFUSED,t.await(0))
        val next=h.issue("fresh",1,{},{},{_,_->fail("enqueue")})
        assertSame(next,h.receive(next.sequence,{true}){true});assertTrue(h.acknowledge(next));h.finish(t)
        assertTrue(h.isCurrent(next));assertEquals(Result.READY,next.await(0))
    }
    @Test fun retiredOrphanDoesNotLeakAndEvenVeryLateDeliveryStillPromotesWithoutActions() {
        val h=MissionForegroundHandoff();val t=h.begin("a",1)
        assertFalse(h.retireUndelivered(t));h.timeout(t);assertTrue(h.retireUndelivered(t))
        var stops=0;h.ifDrained{stops++};assertEquals(1,stops)
        var promoted=false;assertNull(h.receive(t.sequence,{promoted=true;true}){fail("no stale work");false})
        assertTrue(promoted)
    }

    /** The overlay shows a front run before Android answers; the phone is still handed over only on READY. */
    @Test fun frontRunIsShownBeforeTheAnswerButThePhoneWaitsForReady() {
        val order=mutableListOf<String>()
        assertTrue(MissionForegroundEntry.check(true,true,{false},{order+="request";Result.READY},{order+="shown"}){order+="phone"})
        assertEquals(listOf("shown","request","phone"),order)
        order.clear()
        assertThrows(IllegalStateException::class.java) {
            MissionForegroundEntry.check(true,true,{false},{order+="request";Result.TIMED_OUT},{order+="shown"}){order+="phone"}
        }
        assertEquals(listOf("shown","request"),order)
        order.clear()
        assertTrue(MissionForegroundEntry.check(true,false,{false},{error("behind")},{order+="shown"}){order+="phone"})
        assertTrue(order.isEmpty())
    }
}
