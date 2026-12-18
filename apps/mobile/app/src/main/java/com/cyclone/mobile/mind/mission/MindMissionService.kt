package com.cyclone.mobile.mind.mission

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.cyclone.mobile.R
import com.cyclone.mobile.runtime.background.TaskProgressNotification
import com.cyclone.mobile.runtime.background.WorkspaceTasks
import kotlinx.coroutines.*

/** A private visible host only. Android admission and the existing mission owner must both agree
 * before work begins. Neither task completion nor a fast setup error externally stops a pending FGS. */
class MindMissionService : Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var collector:Job?=null
    private var wakeLock:PowerManager.WakeLock?=null
    private var bound:MissionForegroundHandoff.Ticket?=null
    private var firstPromotion:Boolean?=null
    private var lastStartId=0
    private var lastDeliveredTask:String?=null
    private var foreground=false
    private val manager get()=getSystemService(NotificationManager::class.java)
    override fun onBind(intent:Intent?):IBinder?=null

    override fun onCreate() {
        super.onCreate()
        // No mission projection, app-icon loading, provider, or coroutines before Android is acknowledged.
        firstPromotion=promoteBootstrap()
        instance=this
    }
    private fun promoteBootstrap():Boolean = try {
        val notice=bootstrap(this)
        if(Build.VERSION.SDK_INT>=34)startForeground(NOTIFICATION_ID,notice,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID,notice)
        foreground=true;true
    } catch(e:RuntimeException) {
        Log.w(TAG,"Foreground promotion refused: "+e.javaClass.simpleName);false
    }

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        lastStartId=startId
        val token=intent?.getLongExtra(EXTRA_SEQUENCE,-1L)?:-1L
        val request=handoff.receive(token,{firstPromotion?.also{firstPromotion=null}?:promoteBootstrap()},
            knownDelivery={if(bound?.let(handoff::isCurrent)!=true)lastDeliveredTask=it.taskId}) { t ->
            WorkspaceTasks.state.value?.taskId==t.taskId && MindMissions.ownsForegroundStart(t.taskId)
        }
        if(request==null){
            // A delayed old command must not leave the generic notice over a newer, already bound task.
            bound?.takeIf{handoff.isCurrent(it)}?.let { active ->
                WorkspaceTasks.state.value?.takeIf{it.taskId==active.taskId}?.let { task ->
                    runCatching { manager.notify(NOTIFICATION_ID,TaskProgressNotification.build(this,CHANNEL,task)) }
                }
            }
            reconcile();return START_NOT_STICKY
        }
        clearBinding()
        try {
            wakeLock=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Cyclone:mission")
                .apply { setReferenceCounted(false);acquire(request.holdMs.coerceIn(60_000L,MAX_HOLD_MS)) }
            bound=request;lastDeliveredTask=request.taskId
            if(handoff.acknowledge(request)){
                collector=scope.launch {
                    WorkspaceTasks.state.collect { task ->
                        if(task!=null && task.taskId==request.taskId && handoff.isCurrent(request))
                            runCatching { manager.notify(NOTIFICATION_ID,TaskProgressNotification.build(this@MindMissionService,CHANNEL,task)) }
                                .onFailure { Log.w(TAG,"Task notification update failed: "+it.javaClass.simpleName) }
                    }
                }
            }
        } catch(e:RuntimeException) {
            Log.w(TAG,"Foreground task binding refused: "+e.javaClass.simpleName);handoff.reject(request)
        }
        reconcile()
        return START_NOT_STICKY
    }
    private fun clearBinding() {
        collector?.cancel();collector=null
        wakeLock?.let{ if(it.isHeld)runCatching{it.release()} };wakeLock=null;bound=null
    }
    private fun reconcile() {
        val old=bound
        if(old!=null&&!handoff.isCurrent(old))clearBinding()
        if(lastStartId==0)return  // onCreate alone cannot consume a delivered startId.
        handoff.ifDrained {
            // stopSelfResult ignores superseded starts. A newly enqueued request cannot race this call.
            if(!stopSelfResult(lastStartId))return@ifDrained
            if(foreground){
                val task=WorkspaceTasks.state.value
                // The ordinary result notifier and this service share one ID. Restore only current,
                // real owner state; never leave the startup placeholder or an older mission's buttons.
                if(task!=null && (task.taskId==lastDeliveredTask || task.working)){
                    stopForeground(STOP_FOREGROUND_DETACH)
                    runCatching { manager.notify(NOTIFICATION_ID,TaskProgressNotification.build(this,CHANNEL,task)) }
                        .onFailure{runCatching { manager.cancel(NOTIFICATION_ID) }}
                }else stopForeground(STOP_FOREGROUND_REMOVE)
                foreground=false
            }
        }
    }
    override fun onDestroy() {
        if(instance===this)instance=null
        val t=bound
        clearBinding();scope.cancel()
        if(t!=null&&handoff.isCurrent(t)){
            handoff.reject(t);MindMissions.foregroundServiceLost(t.taskId,t.sequence)
        }
        super.onDestroy()
    }
    companion object {
        const val NOTIFICATION_ID=903
        const val CHANNEL="cyclone-agent-task"
        private const val EXTRA_SEQUENCE="foregroundSequence"
        private const val MAX_HOLD_MS=3*60*60_000L
        private const val HOST_WAIT_MS=8_000L  // app-side fallback; never a substitute for Android promotion.
        private const val TAG="CycloneMissionFGS"
        @Volatile private var prepared:Notification?=null
        /** Prepare the channel and static valid notice before enqueue whenever possible. A local
         * notification-construction failure must not create a foreground-start obligation. Cold
         * OS delivery can recreate the same generic notice without looking up any mission. */
        @Synchronized private fun bootstrap(c:Context):Notification {
            prepared?.let{return it}
            c.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL,"Cyclone tasks",NotificationManager.IMPORTANCE_DEFAULT))
            return Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.ic_cyclone_status)
                .setContentTitle("Cyclone task").setContentText("Checking task status")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE).setShowWhen(false).build().also{prepared=it}
        }
        private val handoff=MissionForegroundHandoff()
        @Volatile private var instance:MindMissionService?=null
        private fun reconcileOnMain(){instance?.let { host -> Handler(Looper.getMainLooper()).post { if(instance===host)host.reconcile() } }}
        internal fun begin(context:Context,taskId:String,holdMs:Long):MissionForegroundHandoff.Ticket {
            return handoff.issue(taskId,holdMs,{bootstrap(context.applicationContext)}, { t ->
                checkNotNull(context.startForegroundService(Intent(context,MindMissionService::class.java).putExtra(EXTRA_SEQUENCE,t.sequence)))
            },{stage,e -> Log.w(TAG,"Foreground $stage refused: "+e.javaClass.simpleName);reconcileOnMain()})
        }
        private fun retireLater(t:MissionForegroundHandoff.Ticket){
            Handler(Looper.getMainLooper()).postDelayed({
                if(handoff.retireUndelivered(t))reconcileOnMain()
            },HOST_WAIT_MS)
        }
        /** Only the dedicated mission worker awaits this. Never block Android's service/main callback. */
        internal fun awaitReady(t:MissionForegroundHandoff.Ticket):MissionForegroundHandoff.Result {
            if(Looper.myLooper()==Looper.getMainLooper()){handoff.reject(t);retireLater(t);reconcileOnMain();return MissionForegroundHandoff.Result.REFUSED}
            val status=try{t.await(HOST_WAIT_MS)}catch(e:InterruptedException){Thread.currentThread().interrupt();handoff.cancelPending(t);t.result}
            return if(status==MissionForegroundHandoff.Result.PENDING)handoff.timeout(t).also{retireLater(t);reconcileOnMain()} else status
        }
        internal fun ready(t:MissionForegroundHandoff.Ticket?)=t!=null && handoff.isCurrent(t) && t.result==MissionForegroundHandoff.Result.READY
        internal fun cancelPending(t:MissionForegroundHandoff.Ticket?) { if(t!=null){handoff.cancelPending(t);reconcileOnMain()} }
        internal fun finish(t:MissionForegroundHandoff.Ticket?) { if(t!=null){handoff.finish(t);retireLater(t);reconcileOnMain()} }
    }
}
