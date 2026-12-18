package com.cyclone.mobile.gateway

import android.content.Context
import android.util.AtomicFile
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
    data class Link(val sid: String, val pc: String, val origin: String, val token: String,
                    val binding: ByteArray, val since: Long)
    private fun marker(app: Context) = AtomicFile(File(app.noBackupFilesDir, "telepathic-distance-v1.active"))
    private fun id(app: Context): String? = runCatching {
        marker(app).openRead().use { it.readNBytes(33) }.toString(Charsets.US_ASCII)
            .takeIf { it.matches(Regex("[0-9a-f]{32}")) && it != stoppedSid }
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
    fun revoke(app: Context, sid: String? = null, tellPeer: Boolean = true) {
        val notice = synchronized(this) {
            val saved = current(app)
            if (sid != null && id(app) != sid) return
            val mac = if (tellPeer && saved != null) runCatching {
                val key = root(app,saved)
                try { TelepathicDistance.revocation(key, true, saved.binding) } finally { key.fill(0) }
            }.getOrNull() else null
            stoppedSid = id(app)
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
    @Synchronized fun record(app: Context,id: String,started: Long,ended: Long,status: String): Boolean {
        val link=current(app) ?: return false
        if(started<link.since)return false
        val run=UUID.nameUUIDFromBytes(link.binding+id.toByteArray(Charsets.UTF_8))
        val state=when(status){"COMPLETED"->2;"FAILED"->3;else->4}
        return runCatching {
            TelepathicSenderQueue(app).use { q ->
                q.enqueue(TelepathicDistance.hex(link.binding),EPOCH,run,1,state,(ended-started).coerceIn(0,86_400_000),wire(app,link))
            }
            true
        }.getOrDefault(false)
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
            val revoked=c.fetch("revoke",guard)
            if(revoked!=null) {
                val key=root(app,link)
                val proof=try { TelepathicDistance.revocation(key,false,link.binding) } finally { key.fill(0) }
                if(!MessageDigest.isEqual(revoked,proof))throw SecurityException("Invalid peer revocation")
                revoke(app,link.sid,tellPeer=false)
                return false
            }
            fun acknowledge(ack: ByteArray?): Boolean = synchronized(this) {
                if(ack==null || !active(app,link) || stopped())return@synchronized false
                TelepathicSenderQueue(app).use { it.acknowledge(pair,EPOCH,ack,wire(app,link)) }
            }
            if(!acknowledge(c.fetch("ack",guard))){
                c.put("run",packet,guard)
                acknowledge(c.fetch("ack",guard))
            }
        } catch (e: TelepathicDistanceHttp.Refused) {
            // An untrusted relay may cause loss of availability, not manufacture trust.
            // A missing/retired slot stops polling and requires a fresh invitation.
            if (e.gone()) revoke(app,link.sid,tellPeer=false)
        } catch (_: SecurityException) {
            revoke(app,link.sid,tellPeer=false)
        } catch (_: Exception) {
            // Network unavailable. Existing scheduler retries no sooner than its backoff.
        }
        return !stopped() && active(app,link) && hasPending(app)
    }
}

