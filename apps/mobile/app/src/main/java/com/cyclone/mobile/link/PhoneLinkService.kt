package com.cyclone.mobile.link

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.cyclone.mobile.R
import com.cyclone.mobile.gateway.GatewaySettingsActivity

/**
 * Keeps the Wi-Fi road open with the screen off. Runs only while [PhoneLinkRuntime.shouldRun]; its quiet notification
 * always has Turn off. Android restarts it if it is stopped for memory.
 */
class PhoneLinkService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var wifiLock: WifiManager.WifiLock? = null
    private var network: ConnectivityManager.NetworkCallback? = null
    private var announced: NsdManager.RegistrationListener? = null
    private var addresses: List<String> = emptyList()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "PC link", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while your PC can reach this phone over Wi-Fi."
                setShowBadge(false)
            })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always first: Android stops an app that starts this kind of service and shows nothing.
        runCatching { startForeground(NOTIFICATION, notification()) }.onFailure { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == ACTION_OFF) {
            PhoneLinkRuntime.setWifi(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!PhoneLinkRuntime.shouldRun(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (network == null) open()
        return START_STICKY
    }

    private fun open() {
        // Keeps Wi-Fi quick while the phone is in use. It promises nothing with the screen off: from Android 14 on this is
        // the low-latency lock, which needs the screen on. What keeps the link then is Cyclone being left unrestricted by
        // Android's battery saving, which the owner decides and the notification and Workbench report.
        @Suppress("DEPRECATION")
        wifiLock = runCatching {
            applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "cyclone:link").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(changed: Network) { main.post { networkChanged(lost = false) } }
            override fun onLinkPropertiesChanged(changed: Network, properties: LinkProperties) { main.post { networkChanged(lost = false) } }
            override fun onLost(changed: Network) { main.post { networkChanged(lost = true) } }
        }
        network = callback
        runCatching {
            getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback)
        }
        networkChanged(lost = false)
    }

    /** Listening survives a change of network; old connections and the old announcement don't. */
    private fun networkChanged(lost: Boolean) {
        if (network == null) return
        val port = runCatching { PhoneLinkRuntime.startServer(this) { main.post(::refresh) } }.getOrNull()
        val now = com.cyclone.mobile.share.LanShareRuntime.localAddresses()
        if (lost || (addresses.isNotEmpty() && addresses.none { it in now })) PhoneLinkRuntime.dropConnections()
        if (now != addresses || announced == null) {
            silence()
            if (port != null && now.isNotEmpty()) announce(port)
        }
        addresses = now
        refresh()
    }

    /** Helps the PC find this phone after its address changed. It proves nothing: the keys do. */
    private fun announce(port: Int) {
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) { main.post { if (announced === this) announced = null } }
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
        }
        announced = listener
        runCatching {
            getSystemService(NsdManager::class.java).registerService(
                NsdServiceInfo().apply { serviceName = "Cyclone phone"; serviceType = SERVICE_TYPE; setPort(port) },
                NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { announced = null }
    }

    private fun silence() {
        announced?.let { runCatching { getSystemService(NsdManager::class.java).unregisterService(it) } }
        announced = null
    }

    private fun refresh() {
        if (network != null) getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification())
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, GatewaySettingsActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val off = PendingIntent.getService(this, 1, Intent(this, PhoneLinkService::class.java).setAction(ACTION_OFF), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_cyclone_status)
            .setContentTitle(if (PhoneLinkRuntime.connected()) "Linked to your PC" else "Ready for your PC")
            .setContentText(if (PhoneLinkRuntime.unrestricted(this)) "Over Wi-Fi, also with the screen off."
                else "Over Wi-Fi. With the screen off it can drop: let Cyclone run unrestricted.")
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(null, "Turn off", off).build())
            .build()
    }

    override fun onDestroy() {
        val callback = network
        network = null
        callback?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        silence()
        PhoneLinkRuntime.stopServer()
        runCatching { wifiLock?.release() }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "cyclone_pc_link"
        private const val NOTIFICATION = 42_033
        private const val ACTION_OFF = "com.cyclone.mobile.link.OFF"
        const val SERVICE_TYPE = "_cyclone-link._tcp"

        /** Android may refuse this from the background; opening Cyclone or a restart of the phone tries again. */
        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, PhoneLinkService::class.java)) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, PhoneLinkService::class.java)) }
        }
    }
}
