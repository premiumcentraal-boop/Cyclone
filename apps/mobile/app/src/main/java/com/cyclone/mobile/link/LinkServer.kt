package com.cyclone.mobile.link

import com.cyclone.mobile.share.LanShareProtocol
import com.cyclone.mobile.share.LanShareServer
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The Wi-Fi road of the PC link. The handshake is the one from [LanShareProtocol] under its own version name, so a
 * signature for one can't be used for the other: both sides prove the keys exchanged at "Connect this PC?" and agree fresh
 * AES-256-GCM keys. After it, each record is one gateway request line (PC to phone) or one answer line (phone to PC); the
 * request `id` matches them up.
 *
 * A PC that isn't trusted, or was removed, gets nothing. One connection per PC: a new one replaces the old.
 */
internal class LinkServer(
    private val trust: LanShareServer.TrustLookup,
    private val identity: LanShareServer.PhoneSigner,
    /** (trustId, request line) to answer line. */
    private val onLine: (String, String) -> String,
    private val onChange: () -> Unit = {},
    /** Held for each message, so an answer leaves before the phone sleeps again. */
    private val awake: (() -> Unit) -> Unit = { it() },
    private val bindAddress: InetAddress? = null,
    private val preferredPort: Int = DEFAULT_PORT,
    private val handshakeMs: Long = 5_000,
    private val silentMs: Int = 60_000,
) {
    private class Peer(val trustId: String, val socket: Socket)

    @Volatile private var server: ServerSocket? = null
    @Volatile private var running = false
    private val greeting = AtomicInteger(0)
    private val sockets = java.util.Collections.synchronizedSet(mutableSetOf<Socket>())
    private val peers = java.util.concurrent.ConcurrentHashMap<String, Peer>()
    private val workers = ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, ArrayBlockingQueue(16),
        { Thread(it, "cyclone-link-work").apply { isDaemon = true } }, ThreadPoolExecutor.AbortPolicy())
        .apply { allowCoreThreadTimeOut(true) }

    val port: Int get() = server?.localPort ?: 0
    val isRunning: Boolean get() = running
    fun connectedPcs(): Set<String> = peers.keys.toSet()

    @Synchronized
    fun start(): Int {
        if (running) return port
        val socket = ServerSocket().apply { reuseAddress = true }
        try {
            socket.bind(InetSocketAddress(bindAddress, preferredPort), 4)
            server = socket
        } catch (_: IOException) {
            runCatching { socket.close() }
            server = ServerSocket(0, 4, bindAddress)
        }
        running = true
        val listener = server!!
        Thread({ acceptLoop(listener) }, "cyclone-link-accept").apply { isDaemon = true }.start()
        return listener.localPort
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
        dropAll()
        workers.shutdown()
    }

    /** The owner removed this PC: its connection ends now, not at its next request. */
    fun drop(trustId: String) {
        peers.remove(trustId)?.let { runCatching { it.socket.close() } }
    }

    /** The network went away: old connections can't come back, and holding them would hide that. */
    fun dropAll() {
        synchronized(sockets) { sockets.toList() }.forEach { runCatching { it.close() } }
    }

    private fun acceptLoop(listener: ServerSocket) {
        while (running) {
            val socket = try { listener.accept() } catch (_: Exception) { if (running && !listener.isClosed) continue else break }
            // Only the local network. A phone's mobile-data address is reachable by strangers.
            val from = socket.inetAddress
            if (!(from.isSiteLocalAddress || from.isLinkLocalAddress || from.isLoopbackAddress) || greeting.get() >= MAX_GREETING) {
                runCatching { socket.close() }
                continue
            }
            greeting.incrementAndGet()
            sockets += socket
            Thread({
                val greeted = java.util.concurrent.atomic.AtomicBoolean(false)
                val done = { if (greeted.compareAndSet(false, true)) greeting.decrementAndGet() }
                try {
                    serve(socket) { done() }
                } catch (_: Exception) {
                    // A failed handshake or a PC that went away: close quietly, never crash the phone.
                } finally {
                    done()
                    sockets -= socket
                    runCatching { socket.close() }
                }
            }, "cyclone-link-pc").apply { isDaemon = true }.start()
        }
    }

    private fun serve(socket: Socket, greeted: () -> Unit) {
        socket.tcpNoDelay = true
        val input = BufferedInputStream(socket.getInputStream())
        val output = DataOutputStream(java.io.BufferedOutputStream(socket.getOutputStream()))
        val until = System.nanoTime() + handshakeMs * 1_000_000
        val ephemeral = LanShareProtocol.newEphemeral()
        val phoneNonce = LanShareProtocol.nonce()
        val phoneEph = LanShareProtocol.publicKeyB64(ephemeral.public)
        writeLine(output, JSONObject().put("v", VERSION).put("phoneId", identity.phoneId)
            .put("phoneNonce", phoneNonce).put("phoneEph", phoneEph))

        val hello = JSONObject(readLine(socket, input, until))
        val trustId = hello.optString("trustId")
        val pcNonce = hello.optString("pcNonce")
        val pcEph = hello.optString("pcEph")
        val pcSig = hello.optString("pcSig")
        if (trustId.isBlank() || pcNonce.length !in 16..64 || pcEph.isBlank() || pcSig.isBlank()) return refuse(output, "BAD_HELLO")
        val pcKey = trust.activePcPublicKey(trustId) ?: return refuse(output, "NOT_TRUSTED")
        val transcript = LanShareProtocol.transcript(identity.phoneId, trustId, phoneNonce, pcNonce, phoneEph, pcEph, VERSION)
        if (!verify(pcKey, transcript, pcSig)) return refuse(output, "BAD_SIGNATURE")
        writeLine(output, JSONObject().put("ok", true).put("phoneSig", identity.sign(transcript)))

        val shared = LanShareProtocol.ecdh(ephemeral.private, LanShareProtocol.decodePublicKey(pcEph))
        val keys = LanShareProtocol.deriveKeys(shared, transcript, VERSION)
        val sealer = LanShareProtocol.Sealer(keys.phoneToPc, VERSION)
        val opener = LanShareProtocol.Opener(keys.pcToPhone, VERSION)
        val peer = Peer(trustId, socket)
        // The first record proves the PC holds the fresh key. Until then it can't push out a working connection.
        val records = DataInputStream(input)
        var line = readRecord(records, opener)
        greeted()
        peers.put(trustId, peer)?.let { runCatching { it.socket.close() } }
        onChange()
        try {
            socket.soTimeout = silentMs  // the PC sends a heartbeat every 25 seconds or sooner
            while (running) {
                if (trust.activePcPublicKey(trustId) != pcKey) return
                val request = line
                try {
                    workers.execute {
                        awake {
                            val answer = onLine(trustId, request)
                            // Checked again: the owner may have removed this PC while the request ran.
                            if (trust.activePcPublicKey(trustId) == pcKey) runCatching { writeRecord(output, sealer, answer) }
                                .onFailure { runCatching { socket.close() } }
                            else runCatching { socket.close() }
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    val id = runCatching { JSONObject(request).optString("id") }.getOrDefault("")
                    writeRecord(output, sealer, LinkLedger.refuse(id, "PHONE_APP_BUSY", "Cyclone on the phone is still busy. Try again in a moment."))
                }
                line = readRecord(records, opener)
            }
        } finally {
            peers.remove(trustId, peer)
            onChange()
        }
    }

    private fun readRecord(input: DataInputStream, opener: LanShareProtocol.Opener): String {
        val size = input.readInt()
        if (size !in 29..MAX_REQUEST_BYTES) throw IOException("record size")
        return opener.open(ByteArray(size).also(input::readFully)).toString(Charsets.UTF_8)
    }

    /** Sealing and writing under one lock: the records must leave in the order they were counted. */
    private fun writeRecord(output: DataOutputStream, sealer: LanShareProtocol.Sealer, line: String) = synchronized(output) {
        val sealed = sealer.seal(line.toByteArray(Charsets.UTF_8))
        output.writeInt(sealed.size)
        output.write(sealed)
        output.flush()
    }

    private fun refuse(output: DataOutputStream, code: String) {
        runCatching { writeLine(output, JSONObject().put("ok", false).put("code", code)) }
    }

    private fun verify(pcPublicKey: String, transcript: String, signature: String): Boolean = runCatching {
        java.security.Signature.getInstance("SHA256withECDSA").run {
            initVerify(LanShareProtocol.decodePublicKey(pcPublicKey))
            update(transcript.toByteArray(Charsets.UTF_8))
            verify(LanShareProtocol.unb64(signature))
        }
    }.getOrDefault(false)

    private fun writeLine(output: DataOutputStream, json: JSONObject) {
        output.write((json.toString() + "\n").toByteArray(Charsets.UTF_8))
        output.flush()
    }

    /** One deadline for the whole line, so a stranger can't hold a place by sending a byte at a time. */
    private fun readLine(socket: Socket, input: InputStream, until: Long): String {
        val bytes = java.io.ByteArrayOutputStream()
        while (true) {
            val left = (until - System.nanoTime()) / 1_000_000
            if (left <= 0) throw IOException("handshake took too long")
            socket.soTimeout = left.toInt().coerceAtLeast(1)
            val next = input.read()
            if (next < 0) throw IOException("closed during handshake")
            if (next == '\n'.code) return bytes.toString(Charsets.UTF_8.name())
            bytes.write(next)
            if (bytes.size() > LanShareProtocol.MAX_LINE_BYTES) throw IOException("handshake line too long")
        }
    }

    companion object {
        const val VERSION = "cyclone-link-v1"
        const val DEFAULT_PORT = 47824
        const val MAX_REQUEST_BYTES = 1024 * 1024 + 64
        private const val MAX_GREETING = 4
    }
}
