package com.cyclone.mobile.link

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import com.cyclone.link.LinkAnswer
import com.cyclone.link.LinkGate
import com.cyclone.link.LinkPhone
import com.cyclone.link.LinkServer
import com.cyclone.mobile.gateway.AndroidGatewayPhoneIdentity
import com.cyclone.mobile.gateway.AndroidGatewayTrustRepository
import com.cyclone.mobile.gateway.GatewayDispatcher
import com.cyclone.mobile.gateway.GatewayProtocol
import com.cyclone.mobile.gateway.GatewaySessionStore
import com.cyclone.mobile.share.LanShareRuntime
import org.json.JSONObject

/** One link to the PC over USB and Wi-Fi (docs/TELEPATHIC_LINK.md). The owner turns the Wi-Fi road on; it is off at first. */
internal object PhoneLinkRuntime {
    private const val PREFS = "cyclone_phone_link"
    private const val KEY_WIFI = "wifi"
    const val VERSION = "cyclone-link-v1"
    private const val DEFAULT_PORT = 47824
    @Volatile private var phone: LinkPhone? = null
    @Volatile private var server: LinkServer? = null

    /** The signed session handshake. It carries its own proof and changes nothing by itself. */
    private val handshake = setOf("trust.negotiate", "trust.session.begin", "trust.session.complete")
    internal val gate = LinkGate({ it in handshake }, { it in GatewayProtocol.unauthenticatedOperations || it.startsWith("telepathic.") },
        { it in GatewayProtocol.legacyReadOnlyOperations })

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
    fun handleUsb(context: Context, line: String): LinkAnswer = phone(context).usb(line)

    fun status(context: Context): JSONObject = phone(context).status()

    @Synchronized
    private fun phone(context: Context): LinkPhone = phone ?: LinkPhone(Cyclone(context.applicationContext), gate, SystemClock::elapsedRealtime).also { phone = it }

    private class Cyclone(private val app: Context) : LinkPhone.App {
        override fun name() = "Cyclone"
        override fun on() = GatewaySessionStore.enabled(app)
        /** Null if the session is not good, or is an old read-only one. */
        override fun ownerOf(auth: String): String? = GatewaySessionStore.resolveAuth(app, auth)?.trustId
        override fun run(line: String): String = GatewayDispatcher.handle(app, line)
        override fun fileOps() = setOf("capture.screenshot", "records.picture")
        override fun filesIn() = listOf(app.cacheDir, java.io.File(app.filesDir, "run-records"))
        override fun addresses(): List<String> = LanShareRuntime.localAddresses()
        override fun unrestricted() = unrestricted(app)
    }

    /** Whether Android lets Cyclone use the network with the screen off. Without it the link sleeps when the phone does. */
    fun unrestricted(context: Context): Boolean = runCatching {
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }.getOrDefault(false)

    /** What Settings says about the link now. */
    fun label(context: Context): String = label(
        on = GatewaySessionStore.enabled(context),
        paired = runCatching { AndroidGatewayTrustRepository(context).all().any { it.revokedAtMs == null } }.getOrDefault(false),
        wifi = wifiWanted(context), linked = connected())

    fun label(on: Boolean, paired: Boolean, wifi: Boolean, linked: Boolean): String = when {
        !on -> "Off"
        !paired -> "No PC yet"
        !wifi -> "Cable only"
        linked -> "Linked over Wi-Fi"
        else -> "Wi-Fi on"
    }

    fun connected(): Boolean = server?.connectedPcs()?.isNotEmpty() == true

    @Synchronized
    fun startServer(context: Context, onChange: () -> Unit): Int {
        server?.takeIf { it.isRunning }?.let { return it.port() }
        val app = context.applicationContext
        val identity = AndroidGatewayPhoneIdentity(app)
        val records = AndroidGatewayTrustRepository(app)
        val lock = app.getSystemService(PowerManager::class.java)
        val ownId = identity.phoneId
        val phone = phone(app)
        val next = LinkServer(LinkServer.Config().apply {
            version = VERSION
            this.app = "Cyclone"
            preferredPort = DEFAULT_PORT
            trust = LinkServer.Trust { id -> records.get(id)?.takeIf { it.revokedAtMs == null && it.phoneId == ownId }?.pcPublicKeyBase64 }
            this.identity = object : LinkServer.Signer {
                override fun phoneId() = ownId
                override fun sign(transcript: String): String = identity.sign(transcript)
            }
            onLine = java.util.function.BiFunction(phone::wifi)
            this.onChange = Runnable(onChange)
            working = java.util.function.BiConsumer { road, threads -> com.cyclone.mobile.gateway.GatewayLoad.worksFor(road, threads) }
            awake = java.util.function.Consumer { work ->
                val held = runCatching { lock.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cyclone:link").apply { acquire(15_000L) } }.getOrNull()
                try { work.run() } finally { runCatching { if (held?.isHeld == true) held.release() } }
            }
        })
        val port = next.start()
        server = next
        phone.serving(next)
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
        phone(context).forget(trustId)
        runCatching { sync(context) }
        // Rotating a PC's keys passes here too; it is still paired then. Records are for a paired PC only.
        runCatching {
            if (AndroidGatewayTrustRepository(context).all().none { it.revokedAtMs == null }) com.cyclone.mobile.record.RunRecords.forgetAll(context)
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
