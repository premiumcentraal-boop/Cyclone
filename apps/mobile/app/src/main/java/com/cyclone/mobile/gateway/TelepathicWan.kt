package com.cyclone.mobile.gateway

import android.app.Activity
import android.app.AlertDialog
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONObject
import com.cyclone.mobile.ai.AgentTraceRuntime
import com.cyclone.mobile.ai.AgentTraceStore
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors

/** Explicit per-pair sender authorization. No default endpoint and no control. */
internal object TelepathicWan {
    private const val JOB=734712
    private val worker=Executors.newSingleThreadExecutor()
    private data class Enabled(val trustId:String,val epoch:Long,val binding:ByteArray,
        val endpoint:String,val token:String,val since:Long)
    fun keyPrepared(context:Context,trustId:String,epoch:Long):Boolean =
        GatewayV33TrustManager.withTelepathicTrust(context,trustId,epoch) {
            TelepathicRootVault.currentBinding(context,trustId,epoch);true
        }.getOrDefault(false)
    fun configure(activity:Activity,trustId:String,epoch:Long) {
        val url=EditText(activity).apply { hint="https://your-approved-relay.example"; inputType=InputType.TYPE_TEXT_VARIATION_URI }
        val token=EditText(activity).apply { hint="Phone relay token"; inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val view=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL; addView(url);addView(token) }
        AlertDialog.Builder(activity).setTitle("Enable encrypted run summaries")
            .setMessage("Use a relay you operate or explicitly trust. It receives connection metadata and encrypted run status and elapsed time, not screens, prompts, files, or commands.")
            .setView(view).setNegativeButton("Cancel",null).setPositiveButton("Enable summaries"){ _, _ ->
                val result=runCatching {
                    val endpoint=url.text.toString().trim();val credential=token.text.toString().trim()
                    require(endpoint.length<=350)
                    TelepathicHttpsSender(endpoint,credential) // validate without network
                    GatewayV33TrustManager.withTelepathicTrust(activity,trustId,epoch) {
                        val binding=TelepathicRootVault.currentBinding(activity,trustId,epoch)
                        require(TelepathicRootVault.open(activity,trustId,epoch,binding).also { it.fill(0) }.size==32)
                        TelepathicRootVault.saveRelay(activity,trustId,epoch,binding,
                            JSONObject().put("endpoint",endpoint).put("token",credential)
                                .put("since",System.currentTimeMillis()).toString().toByteArray(StandardCharsets.UTF_8))
                    }.getOrThrow()
                }
                if(result.isFailure) android.widget.Toast.makeText(activity,"Not enabled. Check HTTPS setup, or disable and re-pair to change an existing relay.",android.widget.Toast.LENGTH_LONG).show()
            }.show()
    }
    fun disable(activity:Activity,trustId:String,epoch:Long) {
        AlertDialog.Builder(activity).setTitle("Disable this phone’s summary sync?")
            .setMessage("Pending summaries and the prepared key for this PC will be removed. The USB pairing stays.")
            .setNegativeButton("Cancel",null).setPositiveButton("Disable"){ _, _ ->
                GatewayV33TrustManager.disableTelepathicSync(activity,trustId,epoch)
            }.show()
    }
    private fun load(context:Context,trustId:String,epoch:Long):Enabled? =
        GatewayV33TrustManager.withTelepathicTrust(context,trustId,epoch) {
            val binding=TelepathicRootVault.currentBinding(context,trustId,epoch)
            val bytes=TelepathicRootVault.loadRelay(context,trustId,epoch,binding)
            try {
                val json=JSONObject(bytes.toString(StandardCharsets.UTF_8))
                Enabled(trustId,epoch,binding,json.getString("endpoint"),json.getString("token"),json.getLong("since"))
            } finally {bytes.fill(0)}
        }.getOrNull()
    private fun live(context:Context,config:Enabled):Boolean {
        val fresh=load(context,config.trustId,config.epoch) ?: return false
        return fresh.since==config.since && fresh.endpoint==config.endpoint && fresh.token==config.token
            && MessageDigest.isEqual(fresh.binding,config.binding)
    }
    private fun configs(context:Context):List<Enabled> =
        GatewayV33TrustManager.linkedPcs(context).mapNotNull { load(context,it.trustId,it.generation) }
    private fun hex(bytes:ByteArray)=bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun wire(context:Context,e:Enabled):TelepathicSummaryWire {
        val root=TelepathicRootVault.open(context,e.trustId,e.epoch,e.binding)
        return try {TelepathicSummaryWire(root,e.binding,e.epoch)} finally {root.fill(0)}
    }
    /** Capture consent before committing the completion, not later when a peer happens to be available. */
    fun destinations(context: Context, started: Long): List<AgentTraceStore.SyncDestination> = buildList {
        TelepathicDistanceLinks.current(context)?.takeIf { it.since <= started }?.let {
            add(AgentTraceStore.SyncDestination(hex(it.binding), TelepathicDistance.EPOCH, it.since))
        }
        if (GatewaySessionStore.enabled(context)) configs(context).filter { it.since <= started }.forEach {
            add(AgentTraceStore.SyncDestination(hex(it.binding), it.epoch, it.since))
        }
    }

    /** Source intent is cleared only after idempotent acceptance or conscious discard on consent retirement. */
    private fun promoteCompletions(context: Context): Boolean {
        // Fresh installs and nonparticipants should not create a trace database on app start.
        if (!AgentTraceRuntime.isReady() && !context.getDatabasePath("cyclone_ai_history.db").exists()) return false
        AgentTraceRuntime.initialize(context)
        val store = AgentTraceRuntime.store
        val intents = store.completionIntents(System.currentTimeMillis())
        if (intents.isEmpty()) return false
        val usb = if (GatewaySessionStore.enabled(context)) configs(context) else emptyList()
        intents.forEach { intent ->
            val dest = intent.destination
            val remote = TelepathicDistanceLinks.current(context)?.takeIf {
                it.since == dest.consentSince && dest.epoch == TelepathicDistance.EPOCH && hex(it.binding) == dest.pair
            }
            val cfg = usb.firstOrNull { it.since == dest.consentSince && it.epoch == dest.epoch && hex(it.binding) == dest.pair }
            val resolved = runCatching {
                when {
                    remote != null -> TelepathicDistanceLinks.enqueueCompletion(context, remote, intent)
                    cfg != null -> GatewayV33TrustManager.withTelepathicTrust(context, cfg.trustId, cfg.epoch) {
                        if (live(context, cfg) && GatewaySessionStore.enabled(context)) {
                            val run = UUID.nameUUIDFromBytes(cfg.binding + intent.traceId.toByteArray(StandardCharsets.UTF_8))
                            TelepathicSenderQueue(context).use {
                                it.enqueueTerminalOnce(dest.pair, cfg.epoch, run, intent.state, intent.elapsedMs, wire(context, cfg))
                            }
                        }
                    }.getOrThrow()
                    // Retired scope; this summary must never move to another pairing.
                    else -> Unit
                }
            }.isSuccess
            if (resolved) store.removeCompletionIntent(intent)
        }
        return store.completionIntents(System.currentTimeMillis(), 1).isNotEmpty()
    }
    private fun schedule(context:Context) {
        val js=context.getSystemService(JobScheduler::class.java)
        if(js?.getPendingJob(JOB)==null) js?.schedule(JobInfo.Builder(JOB,ComponentName(context,TelepathicSummaryJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setBackoffCriteria(30_000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
    }
    fun resume(context:Context) {
        worker.execute {
            val pending = runCatching { promoteCompletions(context) }.getOrDefault(true)
            if(pending || TelepathicDistanceLinks.hasPending(context) || GatewaySessionStore.enabled(context) && configs(context).any { e ->
                runCatching { TelepathicSenderQueue(context).use { it.peek(hex(e.binding),e.epoch)!=null } }.getOrDefault(false)
            })schedule(context)
        }
    }
    fun flush(context:Context,stopped:()->Boolean,finished:(Boolean)->Unit) {
        worker.execute {
            var retry=false
            try {
                retry=runCatching { promoteCompletions(context) }.getOrDefault(true)
                retry=runCatching { TelepathicDistanceLinks.flush(context,stopped) }.getOrDefault(false) || retry
                if(GatewaySessionStore.enabled(context)) configs(context).forEach { cfg ->
                    if(stopped()||!live(context,cfg))return@forEach
                    TelepathicSenderQueue(context).use { queue ->
                        val id=hex(cfg.binding)
                        val packet=queue.peek(id,cfg.epoch) ?: return@use
                        val sender=TelepathicHttpsSender(cfg.endpoint,cfg.token)
                        runCatching {
                            if(!stopped()&&live(context,cfg)){
                                fun accept(packetAck:ByteArray?):Boolean {
                                    if(packetAck==null||!live(context,cfg)||stopped())return false
                                    return GatewayV33TrustManager.withTelepathicTrust(context,cfg.trustId,cfg.epoch) {
                                        live(context,cfg)&&queue.acknowledge(id,cfg.epoch,packetAck,wire(context,cfg))
                                    }.getOrDefault(false)
                                }
                                val alreadyReceipted=accept(sender.pollAck())
                                if(!alreadyReceipted&&live(context,cfg)&&!stopped()){
                                    // Broker consumes an old/mismatched ACK on pull. Never let it
                                    // starve the next immutable envelope; resend only this packet.
                                    sender.submit(packet)
                                    if(live(context,cfg)&&!stopped())accept(sender.pollAck())
                                }
                            }
                        }
                        if(live(context,cfg)&&queue.peek(id,cfg.epoch)!=null)retry=true
                    }
                }
            }finally{finished(retry)}
        }
    }
}

class TelepathicSummaryJob: JobService() {
    private val generation=java.util.concurrent.atomic.AtomicLong()
    override fun onStartJob(params:JobParameters):Boolean {
        val mine=generation.incrementAndGet()
        TelepathicWan.flush(applicationContext,{generation.get()!=mine}){ retry ->
            if(generation.get()==mine)jobFinished(params,retry)
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {generation.incrementAndGet();return true}
}
