package com.cyclone.mobile.share

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Serves the phone's screen to trusted PCs over Wi-Fi (see [LanShareProtocol]). View-only: it reads frames and writes
 * them out; it never accepts input, apart from a PC's count of the video it received. Runs only while the owner shares the whole screen (MediaProjection consent and
 * its ongoing notification) and stops with it.
 */
class LanShareServer(
    private val trust: TrustLookup,
    private val identity: PhoneSigner,
    private val frames: FrameSource,
    private val bindAddress: InetAddress? = null,
    private val preferredPort: Int = DEFAULT_PORT,
    private val maxClients: Int = 3,
    private val frameIntervalMs: Long = 100,
    private val keepaliveMs: Long = 2_000,
    private val handshakeTimeoutMs: Int = 5_000,
    private val video: VideoSource? = null,
) {
    /** The screen as H.264. */
    interface VideoSource {
        /** Null when this phone can't right now; the PC then gets pictures. Calls come from the encoder's own threads. */
        fun open(longEdge: Int, fps: Int, bitrate: Int, watcher: VideoWatcher): VideoFeed?
    }

    interface VideoWatcher {
        fun begun(width: Int, height: Int)
        fun ready(): Boolean
        fun packet(data: ByteArray, ptsUs: Long, config: Boolean, key: Boolean)
        /** The screen turned, or the encoder stopped. */
        fun ended()
    }

    interface VideoFeed {
        fun quality(bitrate: Int)
        fun close()
    }

    /** A PC the phone trusts right now, or null (unknown or logged out). */
    fun interface TrustLookup {
        fun activePcPublicKey(trustId: String): String?
    }

    interface PhoneSigner {
        val phoneId: String
        fun sign(transcript: String): String
    }

    /** The latest screen frame as JPEG, or null when nothing new since [afterFrameId]. */
    fun interface FrameSource {
        fun next(afterFrameId: Long): Frame?
    }

    data class Frame(val frameId: Long, val jpeg: ByteArray, val width: Int, val height: Int)

    @Volatile private var server: ServerSocket? = null
    @Volatile private var running = false
    private val clients = AtomicInteger(0)
    private val sockets = java.util.Collections.synchronizedSet(mutableSetOf<Socket>())

    val port: Int get() = server?.localPort ?: 0
    val isRunning: Boolean get() = running

    @Synchronized
    fun start(): Int {
        if (running) return port
        val socket = try {
            ServerSocket(preferredPort, 4, bindAddress)
        } catch (_: SocketException) {
            ServerSocket(0, 4, bindAddress)
        }
        server = socket
        running = true
        Thread({ acceptLoop(socket) }, "cyclone-lan-share-accept").apply { isDaemon = true }.start()
        return socket.localPort
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
        synchronized(sockets) { sockets.toList() }.forEach { runCatching { it.close() } }
    }

    private fun acceptLoop(listener: ServerSocket) {
        while (running) {
            val socket = try {
                listener.accept()
            } catch (_: Exception) {
                break
            }
            if (clients.incrementAndGet() > maxClients) {
                clients.decrementAndGet()
                runCatching { socket.close() }
                continue
            }
            sockets += socket
            Thread({
                try {
                    serve(socket)
                } catch (_: Exception) {
                    // A failed handshake or a PC that went away: close quietly, never crash the phone.
                } finally {
                    sockets -= socket
                    clients.decrementAndGet()
                    runCatching { socket.close() }
                }
            }, "cyclone-lan-share-client").apply { isDaemon = true }.start()
        }
    }

    /** Handshake, then frames until the PC leaves or sharing stops. */
    internal fun serve(socket: Socket) {
        socket.soTimeout = handshakeTimeoutMs
        socket.tcpNoDelay = true
        val input = BufferedInputStream(socket.getInputStream())
        val output = DataOutputStream(socket.getOutputStream())
        val ephemeral = LanShareProtocol.newEphemeral()
        val phoneNonce = LanShareProtocol.nonce()
        val phoneEph = LanShareProtocol.publicKeyB64(ephemeral.public)
        writeLine(output, JSONObject()
            .put("v", LanShareProtocol.VERSION)
            .put("phoneId", identity.phoneId)
            .put("phoneNonce", phoneNonce)
            .put("phoneEph", phoneEph))

        val hello = JSONObject(readLine(input))
        val trustId = hello.optString("trustId")
        val pcNonce = hello.optString("pcNonce")
        val pcEph = hello.optString("pcEph")
        val pcSig = hello.optString("pcSig")
        if (trustId.isBlank() || pcNonce.length !in 16..64 || pcEph.isBlank() || pcSig.isBlank()) return refuse(output, "BAD_HELLO")
        val pcKey = trust.activePcPublicKey(trustId) ?: return refuse(output, "NOT_TRUSTED")
        val transcript = LanShareProtocol.transcript(identity.phoneId, trustId, phoneNonce, pcNonce, phoneEph, pcEph)
        if (!verify(pcKey, transcript, pcSig)) return refuse(output, "BAD_SIGNATURE")
        val wish = hello.optJSONObject("video")?.takeIf { video != null && it.optString("codec") == "avc" }
        writeLine(output, JSONObject().put("ok", true).put("phoneSig", identity.sign(transcript))
            .apply { if (wish != null) put("video", "avc") })

        val shared = LanShareProtocol.ecdh(ephemeral.private, LanShareProtocol.decodePublicKey(pcEph))
        val keys = LanShareProtocol.deriveKeys(shared, transcript)
        val sealer = LanShareProtocol.sealer(keys.phoneToPc)
        socket.soTimeout = 0
        if (wish != null) serveVideo(socket, input, output, sealer, LanShareProtocol.opener(keys.pcToPhone), wish)
        var lastFrame = 0L
        var lastSent = System.currentTimeMillis()
        while (running && !socket.isClosed) {
            val frame = frames.next(lastFrame)
            val now = System.currentTimeMillis()
            if (frame != null) {
                lastFrame = frame.frameId
                writeRecord(output, sealer.seal(byteArrayOf(LanShareProtocol.TYPE_JPEG) + frame.jpeg))
                lastSent = now
            } else if (now - lastSent >= keepaliveMs) {
                val status = JSONObject().put("type", "keepalive").toString().toByteArray(Charsets.UTF_8)
                writeRecord(output, sealer.seal(byteArrayOf(LanShareProtocol.TYPE_STATUS) + status))
                lastSent = now
            }
            Thread.sleep(frameIntervalMs)
        }
    }

    private class Piece(val type: Byte, val body: ByteArray)

    /** Video until the PC leaves. Returns early only when this phone can't make it (any more); pictures take over then. */
    private fun serveVideo(socket: Socket, input: InputStream, output: DataOutputStream, sealer: com.cyclone.link.LinkCrypto.Sealer,
                           opener: com.cyclone.link.LinkCrypto.Opener, wish: JSONObject) {
        val longEdge = wish.optInt("longEdge", 0).coerceIn(0, 8_192)
        val fps = wish.optInt("fps", 30).coerceIn(1, 60)
        val pace = VideoPace(maxBps = if (longEdge in 1..720) 1_500_000 else 12_000_000)
        val queue = LinkedBlockingQueue<Piece>()
        Thread({
            try {
                val data = DataInputStream(input)
                while (true) {
                    require(data.readInt() == 36) { "only a count is accepted" }
                    val count = opener.open(ByteArray(36).also { data.readFully(it) })
                    pace.confirmed(ByteBuffer.wrap(count).long, now())
                }
            } catch (_: Exception) {
                runCatching { socket.close() } // the PC left, or sent something it may not send
                queue += Piece(ENDED, ByteArray(0))
            }
        }, "cyclone-lan-share-count").apply { isDaemon = true }.start()

        var empty = 0 // videos in a row that ended before their first picture, as when the phone is turned twice at once
        while (running && !socket.isClosed) {
            var made = false
            var lastAt = 0L
            val feed = video!!.open(longEdge, fps, pace.bitrate, object : VideoWatcher {
                override fun begun(width: Int, height: Int) {
                    queue += Piece(LanShareProtocol.TYPE_VIDEO_START,
                        JSONObject().put("width", width).put("height", height).put("fps", fps).toString().toByteArray(Charsets.UTF_8))
                }
                override fun ready(): Boolean {
                    val at = now()
                    if (at - lastAt < 1_000 / fps - 3 || !pace.ready(at)) return false
                    lastAt = at
                    return true
                }
                override fun packet(data: ByteArray, ptsUs: Long, config: Boolean, key: Boolean) {
                    val flags = (if (config) 1 else 0) or (if (key) 2 else 0)
                    val body = ByteBuffer.allocate(9 + data.size).put(flags.toByte()).putLong(ptsUs).put(data).array()
                    synchronized(pace) { // counted in the order they are sent
                        pace.sent(body.size, if (config) now() else ptsUs / 1_000, now())
                        queue += Piece(LanShareProtocol.TYPE_VIDEO, body)
                    }
                    made = made || !config
                }
                override fun ended() { queue += Piece(ENDED, ByteArray(0)) }
            }) ?: return
            var toldAt = now()
            try {
                while (running && !socket.isClosed) {
                    val piece = queue.poll(keepaliveMs, TimeUnit.MILLISECONDS)
                    if (piece?.type == ENDED) break
                    if (piece != null) writeRecord(output, sealer.seal(byteArrayOf(piece.type) + piece.body))
                    feed.quality(pace.bitrate)
                    if (now() - toldAt >= keepaliveMs) {
                        toldAt = now()
                        val status = JSONObject().put("type", "keepalive").put("behindMs", pace.behindMs).put("kbps", pace.bitrate / 1_000)
                        writeRecord(output, sealer.seal(byteArrayOf(LanShareProtocol.TYPE_STATUS) + status.toString().toByteArray(Charsets.UTF_8)))
                    }
                }
            } finally { feed.close() }
            if (made) empty = 0 else if (++empty >= EMPTY_VIDEOS) return else Thread.sleep(AGAIN_MS)
        }
    }

    /** The clock Android stamps screen pictures with. */
    private fun now() = System.nanoTime() / 1_000_000

    private fun refuse(output: DataOutputStream, code: String) {
        runCatching { writeLine(output, JSONObject().put("ok", false).put("code", code)) }
    }

    private fun verify(pcPublicKey: String, transcript: String, signature: String): Boolean = runCatching {
        val verifier = java.security.Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(LanShareProtocol.decodePublicKey(pcPublicKey))
        verifier.update(transcript.toByteArray(Charsets.UTF_8))
        verifier.verify(LanShareProtocol.unb64(signature))
    }.getOrDefault(false)

    private fun writeLine(output: DataOutputStream, json: JSONObject) {
        output.write((json.toString() + "\n").toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun writeRecord(output: DataOutputStream, sealed: ByteArray) {
        output.writeInt(sealed.size)
        output.write(sealed)
        output.flush()
    }

    private fun readLine(input: InputStream): String {
        val bytes = java.io.ByteArrayOutputStream()
        while (true) {
            val next = input.read()
            if (next < 0) throw SocketException("closed during handshake")
            if (next == '\n'.code) break
            bytes.write(next)
            if (bytes.size() > LanShareProtocol.MAX_LINE_BYTES) throw SocketException("handshake line too long")
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    companion object {
        const val DEFAULT_PORT = 47823
        private const val ENDED: Byte = 0
        private const val EMPTY_VIDEOS = 4
        private const val AGAIN_MS = 250L
    }
}
