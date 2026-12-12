package com.cyclone.mobile.mind.mission

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Process-local handshake for this non-exported, same-process service. No task text or Android
 * state is stored here. A finish is never permission to tear down a pending Android FGS start. */
internal class MissionForegroundHandoff {
    enum class Result { PENDING, READY, CANCELLED, REFUSED, TIMED_OUT }
    class Ticket internal constructor(val sequence:Long,val taskId:String,val holdMs:Long) {
        private val latch=CountDownLatch(1)
        @Volatile var result=Result.PENDING; private set
        internal fun resolve(value:Result) { if(result==Result.PENDING){result=value;latch.countDown()} }
        fun await(ms:Long):Result { latch.await(ms,TimeUnit.MILLISECONDS);return result }
    }
    private var sequence=0L
    private var wanted:Ticket?=null
    private val pending=mutableMapOf<Long,Ticket>()
    @Synchronized fun begin(taskId:String,holdMs:Long):Ticket {
        wanted?.resolve(Result.CANCELLED)
        return Ticket(++sequence,taskId,holdMs).also { wanted=it;pending[it.sequence]=it }
    }
    /** The framework rejected the enqueue synchronously, so there is no platform start to drain. */
    @Synchronized fun enqueueRefused(t:Ticket) { pending.remove(t.sequence);clear(t,Result.REFUSED) }
    /** Prepare the immutable notification first. Either rejection has no platform start to drain.
     * Keep the exception type available in local diagnostics, not the goal, key, or screen contents. */
    fun issue(taskId:String,holdMs:Long,prepare:()->Unit,enqueue:(Ticket)->Unit,onRefused:(String,RuntimeException)->Unit):Ticket {
        val t=begin(taskId,holdMs)
        var stage="notification preparation"
        try { prepare();stage="Android enqueue";enqueue(t) }
        catch(e:RuntimeException){enqueueRefused(t);onRefused(stage,e)}
        return t
    }
    /** A cancelled ticket can outlive an OEM-lost delivery. After a grace period keep no orphan
     * request in memory. An actual service can stop only via Android's latest delivered startId;
     * a late/unknown delivery still promotes and grants no work. */
    @Synchronized fun retireUndelivered(t:Ticket):Boolean {
        if(wanted===t || t.result==Result.PENDING)return false
        return pending.remove(t.sequence)!=null
    }
    /** Android must be promoted before *any* stale/missing/terminal test, including unknown redelivery. */
    fun receive(token:Long,promote:()->Boolean,knownDelivery:(Ticket)->Unit={},eligible:(Ticket)->Boolean):Ticket? {
        val promoted=promote()
        val t=synchronized(this){pending.remove(token)} ?: return null
        knownDelivery(t)
        if(!isCurrent(t))return null
        if(!promoted||!eligible(t)){reject(t);return null}
        return if(isCurrent(t))t else null
    }
    @Synchronized fun acknowledge(t:Ticket):Boolean {
        if(wanted!==t)return false
        t.resolve(Result.READY);return true
    }
    @Synchronized fun timeout(t:Ticket):Result {
        if(t.result==Result.PENDING)clear(t,Result.TIMED_OUT)
        return t.result
    }
    @Synchronized fun reject(t:Ticket) = clear(t,Result.REFUSED)
    @Synchronized fun finish(t:Ticket) = clear(t,Result.CANCELLED)
    @Synchronized fun cancelPending(t:Ticket) { if(t.result==Result.PENDING)clear(t,Result.CANCELLED) }
    @Synchronized fun isCurrent(t:Ticket):Boolean = wanted===t
    /** Serialize the final platform stop with the next registration, including another run of the same task. */
    @Synchronized fun ifDrained(stop:()->Unit) { if(wanted==null && pending.isEmpty())stop() }
    private fun clear(t:Ticket,why:Result) { if(wanted===t)wanted=null;t.resolve(why) }
}


/** The exact first-request gate called by MindMissions.execute. Local configuration is tested before
 * requesting any system service. Only an acknowledged foreground run can claim the phone. */
internal object MissionForegroundEntry {
    /** [announce] shows the run on the overlay while Android starts the service (up to several seconds). It must
     * not hand Cyclone the phone: only [takeFront], after the acknowledgement, does that. */
    fun check(configured:Boolean,front:Boolean,stopping:()->Boolean,request:()->MissionForegroundHandoff.Result,
              announce:()->Unit={},takeFront:()->Unit):Boolean {
        require(configured) { "Add your OpenRouter API key in Cyclone's AI settings first." }
        if(stopping())return false
        if(!front)return true
        announce()
        val status=request()
        if(stopping())return false
        check(status==MissionForegroundHandoff.Result.READY) { message(status) }
        takeFront()
        return true
    }
    fun message(status:MissionForegroundHandoff.Result):String =
        if(status==MissionForegroundHandoff.Result.TIMED_OUT)"Cyclone could not start its visible task service in time. Open Cyclone and try again."
        else "Android did not start Cyclone’s visible task service. Open Cyclone and try again."
}
