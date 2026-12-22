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
    fun handleUsb(context: Context, line: String): String = ping(context, line) ?: ledger(context).handle(line)

    private fun handleWifi(context: Context, trustId: String, line: String): String =
        ping(context, line)
            ?: LinkGate.refusal(line, trustId) { auth -> GatewaySessionStore.resolveAuth(context, auth)?.trustId }
            ?: ledger(context).handle(line)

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
            .put("addresses", JSONArray(if (live != null) LanShareRuntime.localAddresses() else emptyList()))
    }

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
        runCatching { sync(context) }
    }

    @Synchronized
    private fun ledger(context: Context): LinkLedger = ledger ?: context.applicationContext.let { app ->
        LinkLedger(boot, SystemClock::elapsedRealtime,
            authorized = { GatewaySessionStore.resolveAuth(app, it) != null },
            run = { GatewayDispatcher.handle(app, it) }).also { ledger = it }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
