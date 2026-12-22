package com.cyclone.mobile.link

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import com.cyclone.mobile.gateway.AndroidGatewayPhoneIdentity
import com.cyclone.mobile.gateway.AndroidGatewayTrustRepository
import com.cyclone.mobile.gateway.GatewayDispatcher
import com.cyclone.mobile.gateway.GatewaySessionStore
import com.cyclone.mobile.gateway.GatewayV33TrustManager
import com.cyclone.mobile.share.LanShareProtocol
import com.cyclone.mobile.share.LanShareRuntime
import com.cyclone.mobile.share.LanShareServer
import org.json.JSONArray
import org.json.JSONObject

/** One link to the PC over USB and Wi-Fi (docs/TELEPATHIC_LINK.md). The owner turns the Wi-Fi road on; it is off at first. */
internal object PhoneLinkRuntime {
    private const val PREFS = "cyclone_phone_link"
    private const val KEY_WIFI = "wifi"
    private const val PING = "link.ping"
    private val boot = LanShareProtocol.nonce()
    private val blobs = LinkBlobs(SystemClock::elapsedRealtime, LanShareProtocol::nonce)
    @Volatile private var ledger: LinkLedger? = null
    @Volatile private var server: LinkServer? = null

    fun wifiWanted(context: Context): Boolean = prefs(context).getBoolean(KEY_WIFI, false)

    fun setWifi(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_WIFI, on).apply()
        sync(context)
    }

    /** Only while the owner has it on, the PC gateway is on and a PC is paired. */
    fun shouldRun(context: Context): Boolean = wifiWanted(context) && GatewaySessionStore.enabled(context) &&
        runCatching { AndroidGatewayTrustRepository(context).all().any { it.revokedAtMs == null } }.getOrDefault(false)

    fun sync(context: Context) {
        val app = context.applicationContext
        if (shouldRun(app)) PhoneLinkService.start(app) else PhoneLinkService.stop(app)
    }

    /** A line from the USB socket. */
    fun handleUsb(context: Context, line: String): LinkAnswer = ping(context, line)?.let { LinkAnswer(it) } ?: handle(context, line)

    private fun handleWifi(context: Context, trustId: String, line: String): LinkAnswer =
        (ping(context, line) ?: LinkGate.refusal(line, trustId) { ownerOf(context, it) })?.let { LinkAnswer(it) } ?: handle(context, line)

    private fun handle(context: Context, line: String): LinkAnswer =
        piece(context, line) ?: blobs.shape(line, ledger(context).handle(line), listOf(context.cacheDir, java.io.File(context.filesDir, "run-records"))) { ownerOf(context, it) }

    /** The PC a session belongs to; null if the session is not good, or is an old read-only one. */
    private fun ownerOf(context: Context, auth: String): String? = GatewaySessionStore.resolveAuth(context, auth)?.trustId

    private fun piece(context: Context, line: String): LinkAnswer? {
        if (!line.contains(LinkBlobs.OP)) return null
        val json = runCatching { JSONObject(line) }.getOrNull()?.takeIf { it.optString("op") == LinkBlobs.OP } ?: return null
        val id = json.optString("id")
        val owner = ownerOf(context, json.optString("auth")).takeIf { GatewaySessionStore.enabled(context) }
            ?: return LinkAnswer(LinkLedger.refuse(id, "AUTH_REJECTED", "Trusted session is invalid, expired or revoked"))
        return blobs.piece(id, owner, json.optJSONObject("args") ?: JSONObject())
    }

    /** The heartbeat. It needs no session, so the link can stay up while the phone is locked. It says nothing private. */
    private fun ping(context: Context, line: String): String? {
        if (!line.contains(PING)) return null
        val json = runCatching { JSONObject(line) }.getOrNull()?.takeIf { it.optString("op") == PING } ?: return null
        return JSONObject().put("id", json.optString("id")).put("ok", true).put("error", JSONObject.NULL)
            .put("result", status(context).put("clock", SystemClock.elapsedRealtime())).toString()
    }

    fun status(context: Context): JSONObject {
        val live = server?.takeIf { it.isRunning }
        return JSONObject().put("v", 1).put("boot", boot)
            .put("wifi", live != null)
            .put("port", live?.port ?: JSONObject.NULL)
            .put("lanes", JSONArray(listOf(LinkServer.DATA)))
            .put("unrestricted", unrestricted(context))
            .put("addresses", JSONArray(if (live != null) LanShareRuntime.localAddresses() else emptyList()))
    }

    /** Whether Android lets Cyclone use the network with the screen off. Without it the link sleeps when the phone does. */
    fun unrestricted(context: Context): Boolean = runCatching {
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }.getOrDefault(false)

    fun connected(): Boolean = server?.connectedPcs()?.isNotEmpty() == true

    @Synchronized
    fun startServer(context: Context, onChange: () -> Unit): Int {
        server?.takeIf { it.isRunning }?.let { return it.port }
        val app = context.applicationContext
        val identity = AndroidGatewayPhoneIdentity(app)
        val records = AndroidGatewayTrustRepository(app)
        val lock = app.getSystemService(PowerManager::class.java)
        val ownId = identity.phoneId
        val next = LinkServer(
            trust = { id -> records.get(id)?.takeIf { it.revokedAtMs == null && it.phoneId == ownId }?.pcPublicKeyBase64 },
            identity = object : LanShareServer.PhoneSigner {
                override val phoneId = ownId
                override fun sign(transcript: String): String = identity.sign(transcript)
            },
            onLine = { trustId, line -> handleWifi(app, trustId, line) },
            onChange = onChange,
            awake = { work ->
                val held = runCatching { lock.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cyclone:link").apply { acquire(15_000L) } }.getOrNull()
                try { work() } finally { runCatching { if (held?.isHeld == true) held.release() } }
            },
        )
        val port = next.start()
        server = next
        return port
    }

    @Synchronized
    fun stopServer() {
        server?.stop()
        server = null
    }

    fun dropConnections() { server?.dropAll() }

    /** The owner removed a PC, on this phone or from that PC. */
    fun onPcRemoved(context: Context, trustId: String) {
        server?.drop(trustId)
        blobs.forget(trustId)
        runCatching { sync(context) }
        // Rotating a PC's keys passes here too; it is still paired then. Records are for a paired PC only.
        runCatching {
            if (AndroidGatewayTrustRepository(context).all().none { it.revokedAtMs == null }) com.cyclone.mobile.record.RunRecords.forgetAll(context)
        }
    }

    @Synchronized
    private fun ledger(context: Context): LinkLedger = ledger ?: context.applicationContext.let { app ->
        LinkLedger(boot, SystemClock::elapsedRealtime,
            authorized = { GatewaySessionStore.resolveAuth(app, it) != null },
            run = { GatewayDispatcher.handle(app, it) }).also { ledger = it }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
