package com.cyclone.mobile.gateway

import android.content.Context
import android.util.AtomicFile
import com.cyclone.mobile.ai.AgentTraceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

/**
 * One separate summary-only slot, never a GatewayTrustedPc or route credential.
 * Commit the marker last. The existing Android Keystore vault wraps the key
 * and relay credential; no backup/export or identity duplication.
 */
internal object TelepathicDistanceLinks {
    private const val VAULT = "distance-owner-v1"
    private const val EPOCH = TelepathicDistance.EPOCH
    private val sockets = mutableSetOf<HttpsURLConnection>()
    private var stoppedSid: String? = null
    private val statusState = MutableStateFlow(DistanceConnectionStatus())
    val status = statusState.asStateFlow()
    data class Link(val sid: String, val pc: String, val origin: String, val token: String,
                    val binding: ByteArray, val since: Long)
    private fun revokedMarker(app: Context) = AtomicFile(File(app.noBackupFilesDir, "telepathic-distance-v1.revoked"))
    private fun authenticatedRevoked(app: Context): DistanceConnectionStatus? = runCatching {
        val fields = revokedMarker(app).openRead().use { it.readNBytes(64) }.toString(Charsets.US_ASCII).split(' ')
        val sid = fields.first().takeIf { it.matches(Regex("[0-9a-f]{32}")) } ?: return null
        DistanceConnectionStatus(sid, DistanceConnectionCondition.REVOKED,
            fields.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0 })
    }.getOrNull()
    private fun storeRevoked(app: Context, sid: String, lastReceipt: Long?) {
        val file = revokedMarker(app)
        val out = file.startWrite()
        try {
            out.write("$sid ${lastReceipt ?: 0L}".toByteArray(Charsets.US_ASCII))
            file.finishWrite(out)
        } catch (e: Exception) { file.failWrite(out);throw e }
    }
    private fun marker(app: Context) = AtomicFile(File(app.noBackupFilesDir, "telepathic-distance-v1.active"))
    private fun id(app: Context): String? = runCatching {
        marker(app).openRead().use { it.readNBytes(33) }.toString(Charsets.US_ASCII)
            .takeIf { it.matches(Regex("[0-9a-f]{32}")) && it != stoppedSid && it != authenticatedRevoked(app)?.sid }
    }.getOrNull()
    @Synchronized fun current(app: Context): Link? {
        val sid = id(app) ?: return null
        return runCatching {
            val binding = TelepathicRootVault.currentBinding(app, VAULT, EPOCH)
            val clear = TelepathicRootVault.loadRelay(app, VAULT, EPOCH, binding)
            try {
                val cfg = JSONObject(clear.toString(Charsets.UTF_8))
                require(cfg.getString("sid") == sid)
                Link(sid,cfg.getString("pc"),cfg.getString("origin"),cfg.getString("token"),
                    binding,cfg.getLong("since"))
            } finally { clear.fill(0) }
        }.getOrNull()
    }
    @Synchronized fun install(app: Context, established: TelepathicDistance.Established) {
        check(id(app) == null)
        // Retire orphaned material from an interrupted commit before using the single slot.
        TelepathicRootVault.retire(app, VAULT)
        val f = marker(app)
        try {
            TelepathicRootVault.protect(app, VAULT, EPOCH, established.binding, established.root)
            val clear = JSONObject().put("sid",established.sid).put("pc",established.pc)
                .put("origin",established.relay).put("token",established.token)
                .put("since",System.currentTimeMillis()).toString().toByteArray(Charsets.UTF_8)
            try { TelepathicRootVault.saveRelay(app, VAULT, EPOCH, established.binding, clear) }
            finally { clear.fill(0) }
            val out=f.startWrite()
            try { out.write(established.sid.toByteArray(Charsets.US_ASCII));f.finishWrite(out) }
            catch (e: Exception){f.failWrite(out);throw e}
            stoppedSid=null
            revokedMarker(app).delete()
            statusState.value = DistanceConnectionStatus(established.sid, DistanceConnectionCondition.SAVED)
        } catch (e: Exception) {
            f.delete()
            runCatching { TelepathicRootVault.retire(app,VAULT) }
            throw e
        }
    }
    @Synchronized private fun active(app: Context, link: Link) = id(app) == link.sid
    private fun guard(app: Context, link: Link, stopped: () -> Boolean) = object : TelepathicDistanceHttp.Guard {
        override fun opened(c: HttpsURLConnection) = synchronized(TelepathicDistanceLinks) {
            if (stopped() || !active(app,link)) throw IOException("Summary link was stopped")
            sockets.add(c)
            Unit
        }
        override fun closed(c: HttpsURLConnection) { synchronized(TelepathicDistanceLinks) { sockets.remove(c) } }
    }
    private fun client(link: Link) = TelepathicDistanceHttp(link.origin,link.sid,link.token)
    @Synchronized private fun root(app: Context, link: Link): ByteArray {
        check(active(app,link))
        return TelepathicRootVault.open(app,VAULT,EPOCH,link.binding)
    }
    private fun wire(app: Context, link: Link): TelepathicSummaryWire {
        val key=root(app,link)
        return try { TelepathicSummaryWire(key,link.binding,EPOCH) } finally { key.fill(0) }
    }
    /** The optional single revoke frame is the only allowed request after local fence. */
    fun revoke(app: Context, sid: String? = null, tellPeer: Boolean = true) = retire(app, sid, tellPeer, peerRevoked = false)

    private fun retire(app: Context, sid: String?, tellPeer: Boolean, peerRevoked: Boolean) {
        val notice = synchronized(this) {
            val saved = current(app)
            if (sid != null && id(app) != sid) return
            val mac = if (tellPeer && saved != null) runCatching {
                val key = root(app,saved)
                try { TelepathicDistance.revocation(key, true, saved.binding) } finally { key.fill(0) }
            }.getOrNull() else null
            stoppedSid = id(app)
            // Persist the authenticated distinction; even after a crash this SID cannot start a request.
            if (peerRevoked && saved != null) {
                val last = lastReceipt(app, saved)
                runCatching { storeRevoked(app, saved.sid, last) } // Still destroy the active slot if storage is unavailable.
                statusState.value = DistanceConnectionStatus(saved.sid, DistanceConnectionCondition.REVOKED, last)
            } else {
                revokedMarker(app).delete()
                statusState.value = DistanceConnectionStatus()
            }
            marker(app).delete()
            sockets.toList().forEach { runCatching { it.disconnect() } }
            sockets.clear()
            // Key deletion is separate from historical local reports; the outbox is destroyed.
            runCatching { TelepathicRootVault.retire(app,VAULT) }
            saved?.let {
                runCatching { TelepathicSenderQueue(app).use { q -> q.revokeLocally(TelepathicDistance.hex(it.binding), EPOCH) } }
            }
            if (mac != null && saved != null) saved to mac else null
        }
        notice?.let { (saved, mac) -> runCatching { client(saved).put("revoke",mac,null) } }
    }
    @Synchronized fun enqueueCompletion(app: Context, link: Link, intent: AgentTraceStore.CompletionIntent) {
        if (!active(app, link)) return // Revocation retired this exact consent scope.
        val pair = TelepathicDistance.hex(link.binding)
        check(intent.destination == AgentTraceStore.SyncDestination(pair, EPOCH, link.since))
        val run = UUID.nameUUIDFromBytes(link.binding + intent.traceId.toByteArray(Charsets.UTF_8))
        TelepathicSenderQueue(app).use { it.enqueueTerminalOnce(pair, EPOCH, run, intent.state, intent.elapsedMs, wire(app, link)) }
    }

    private fun lastReceipt(app: Context, link: Link): Long? = runCatching {
        TelepathicSenderQueue(app).use { it.lastReceipt(TelepathicDistance.hex(link.binding), EPOCH) }
    }.getOrNull()

    /** Local state + last exact ACK, no network side effects. Run off the main thread. */
    @Synchronized fun refreshSaved(app: Context): Link? {
        val link = current(app)
        if (link == null) {
            statusState.value = authenticatedRevoked(app) ?: DistanceConnectionStatus()
        } else if (statusState.value.sid != link.sid) {
            statusState.value = DistanceConnectionStatus(link.sid, DistanceConnectionCondition.SAVED, lastReceipt(app, link))
        }
        return link
    }

    @Synchronized private fun publish(app: Context, link: Link, health: DistanceConnectionCondition) {
        if (active(app, link)) statusState.value = DistanceConnectionStatus(link.sid, health, lastReceipt(app, link))
    }

    /** Explicit foreground check from settings. This does not send an envelope or consume an ACK. */
    fun checkConnection(app: Context, stopped: () -> Boolean) {
        val link = refreshSaved(app) ?: return
        if (stopped()) return
        val guard = guard(app, link, stopped)
        try {
            if (checkPeer(app, link, client(link), guard, stopped) && !stopped())
                publish(app, link, DistanceConnectionCondition.RELAY_REACHABLE)
        } catch (_: Exception) {
            if (!stopped()) publish(app, link, DistanceConnectionCondition.UNREACHABLE)
        }
    }

    private fun checkPeer(app: Context, link: Link, client: TelepathicDistanceHttp, guard: TelepathicDistanceHttp.Guard,
                          stopped: () -> Boolean): Boolean {
        val notice = client.fetch("revoke", guard) ?: return true
        if (stopped()) return false
        val key = root(app, link)
        val proof = try { TelepathicDistance.revocation(key, false, link.binding) } finally { key.fill(0) }
        if (!MessageDigest.isEqual(notice, proof)) throw SecurityException("Invalid peer revocation")
        retire(app, link.sid, tellPeer = false, peerRevoked = true)
        return false
    }

    @Synchronized fun hasPending(app: Context): Boolean {
        val link=current(app) ?: return false
        return runCatching {
            TelepathicSenderQueue(app).use { it.peek(TelepathicDistance.hex(link.binding),EPOCH)!=null }
        }.getOrDefault(false)
    }
    fun flush(app: Context, stopped: () -> Boolean): Boolean {
        val link=current(app) ?: return false
        if(stopped())return false
        val pair=TelepathicDistance.hex(link.binding)
        val packet=synchronized(this){
            if(!active(app,link))return false
            TelepathicSenderQueue(app).use { it.peek(pair,EPOCH) }
        } ?: return false
        try {
            val c=client(link)
            val guard=guard(app,link,stopped)
            if (!checkPeer(app, link, c, guard, stopped)) return false
            fun acknowledge(ack: ByteArray?): Boolean = synchronized(this) {
                if(ack==null || !active(app,link) || stopped())return@synchronized false
                TelepathicSenderQueue(app).use { it.acknowledge(pair,EPOCH,ack,wire(app,link)) }
            }
            if(!acknowledge(c.fetch("ack",guard))){
                c.put("run",packet,guard)
                acknowledge(c.fetch("ack",guard))
            }
            if (!stopped()) publish(app, link, DistanceConnectionCondition.RELAY_REACHABLE)
        } catch (_: Exception) {
            // HTTP refusal, bad frames and loss of availability are not authenticated peer revocation.
            if (!stopped()) publish(app, link, DistanceConnectionCondition.UNREACHABLE)
        }
        return !stopped() && active(app,link) && hasPending(app)
    }
}
