package com.cyclone.mobile.share

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import java.security.KeyPair
import java.security.Signature

class LanShareServerTest {
    private fun ecKeyPair(): KeyPair = LanShareProtocol.newEphemeral()

    private fun sign(pair: KeyPair, text: String): String = Signature.getInstance("SHA256withECDSA").run {
        initSign(pair.private)
        update(text.toByteArray(Charsets.UTF_8))
        LanShareProtocol.b64(sign())
    }

    private fun verify(publicKey: String, text: String, sig: String): Boolean = Signature.getInstance("SHA256withECDSA").run {
        initVerify(LanShareProtocol.decodePublicKey(publicKey))
        update(text.toByteArray(Charsets.UTF_8))
        verify(LanShareProtocol.unb64(sig))
    }

    private val phoneKey = ecKeyPair()
    private val pcKey = ecKeyPair()
    private val phone = object : LanShareServer.PhoneSigner {
        override val phoneId = "phone-abc"
        override fun sign(transcript: String) = sign(phoneKey, transcript)
    }
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())

    private fun server(trusted: Boolean): LanShareServer = LanShareServer(
        trust = { id -> if (trusted && id == "trust-1") LanShareProtocol.publicKeyB64(pcKey.public) else null },
        identity = phone,
        frames = { after -> if (after < 1) LanShareServer.Frame(1, jpeg, 4, 8) else null },
        bindAddress = InetAddress.getLoopbackAddress(),
        preferredPort = 0,
        frameIntervalMs = 10,
    )

    private fun line(input: BufferedInputStream): JSONObject {
        val out = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) break
            out.append(c.toChar())
        }
        return JSONObject(out.toString())
    }

    /** Plays the PC: verifies the phone, derives keys, returns the first frame's payload. */
    private fun connectAsPc(port: Int, trustId: String = "trust-1", tamper: Boolean = false): Pair<JSONObject, ByteArray?> {
        Socket(InetAddress.getLoopbackAddress(), port).use { socket ->
            val input = BufferedInputStream(socket.getInputStream())
            val hello = line(input)
            val ephemeral = ecKeyPair()
            val pcNonce = LanShareProtocol.nonce()
            val pcEph = LanShareProtocol.publicKeyB64(ephemeral.public)
            val transcript = LanShareProtocol.transcript(hello.getString("phoneId"), trustId, hello.getString("phoneNonce"), pcNonce, hello.getString("phoneEph"), pcEph)
            val signature = sign(pcKey, if (tamper) transcript + "x" else transcript)
            socket.getOutputStream().write((JSONObject().put("trustId", trustId).put("pcNonce", pcNonce).put("pcEph", pcEph).put("pcSig", signature).toString() + "\n").toByteArray())
            val reply = line(input)
            if (!reply.optBoolean("ok")) return reply to null
            assertTrue("the phone proves who it is", verify(LanShareProtocol.publicKeyB64(phoneKey.public), transcript, reply.getString("phoneSig")))
            val keys = LanShareProtocol.deriveKeys(LanShareProtocol.ecdh(ephemeral.private, LanShareProtocol.decodePublicKey(hello.getString("phoneEph"))), transcript)
            val data = DataInputStream(input)
            val sealed = ByteArray(data.readInt()).also { data.readFully(it) }
            return reply to LanShareProtocol.opener(keys.phoneToPc).open(sealed)
        }
    }

    @Test
    fun aTrustedPcGetsEncryptedFramesAndVerifiesThePhone() {
        val share = server(trusted = true)
        val port = share.start()
        try {
            val (reply, payload) = connectAsPc(port)
            assertTrue(reply.getBoolean("ok"))
            assertEquals(LanShareProtocol.TYPE_JPEG, payload!![0])
            assertArrayEquals(jpeg, payload.copyOfRange(1, payload.size))
        } finally {
            share.stop()
        }
        assertFalse(share.isRunning)
    }

    /** Plays a PC that can show video: [answer] is what it says after each video record it got. */
    private fun watch(share: LanShareServer, records: Int, answer: (DataOutputStream, com.cyclone.link.LinkCrypto.Sealer, Long) -> Unit): List<ByteArray> =
        Socket(InetAddress.getLoopbackAddress(), share.port).use { socket ->
            socket.soTimeout = 5_000
            val input = BufferedInputStream(socket.getInputStream())
            val hello = line(input)
            val own = ecKeyPair()
            val nonce = LanShareProtocol.nonce()
            val eph = LanShareProtocol.publicKeyB64(own.public)
            val text = LanShareProtocol.transcript(hello.getString("phoneId"), "trust-1", hello.getString("phoneNonce"), nonce, hello.getString("phoneEph"), eph)
            val out = DataOutputStream(socket.getOutputStream())
            out.write((JSONObject().put("trustId", "trust-1").put("pcNonce", nonce).put("pcEph", eph).put("pcSig", sign(pcKey, text))
                .put("video", JSONObject().put("codec", "avc").put("longEdge", 0).put("fps", 60)).toString() + "\n").toByteArray())
            line(input)
            val keys = LanShareProtocol.deriveKeys(LanShareProtocol.ecdh(own.private, LanShareProtocol.decodePublicKey(hello.getString("phoneEph"))), text)
            val opener = LanShareProtocol.opener(keys.phoneToPc)
            val sealer = LanShareProtocol.sealer(keys.pcToPhone)
            val data = DataInputStream(input)
            val got = mutableListOf<ByteArray>()
            var videos = 0L
            while (got.size < records) {
                val size = try { data.readInt() } catch (_: java.io.IOException) { break }
                got += opener.open(ByteArray(size).also { data.readFully(it) })
                if (got.last()[0] == LanShareProtocol.TYPE_VIDEO) answer(out, sealer, ++videos)
            }
            got
        }

    private class Screen(val packets: Int) : LanShareServer.VideoSource {
        val opened = java.util.concurrent.atomic.AtomicInteger()
        val closed = java.util.concurrent.atomic.AtomicInteger()
        override fun open(longEdge: Int, fps: Int, bitrate: Int, watcher: LanShareServer.VideoWatcher): LanShareServer.VideoFeed? {
            if (opened.incrementAndGet() > 2) return null
            watcher.begun(1080, 2400)
            watcher.packet(byteArrayOf(9), 0, config = true, key = false)
            repeat(packets) { watcher.packet(byteArrayOf(it.toByte()), it * 1_000L, config = false, key = it == 0) }
            if (packets > 0) watcher.ended()
            return object : LanShareServer.VideoFeed {
                override fun quality(bitrate: Int) = Unit
                override fun close() { closed.incrementAndGet() }
            }
        }
    }

    private fun videoServer(screen: Screen) = LanShareServer(
        trust = { LanShareProtocol.publicKeyB64(pcKey.public) }, identity = phone,
        frames = { after -> if (after < 1) LanShareServer.Frame(1, jpeg, 4, 8) else null },
        bindAddress = InetAddress.getLoopbackAddress(), preferredPort = 0, frameIntervalMs = 10, keepaliveMs = 50, video = screen)

    private fun count(value: Long) = java.nio.ByteBuffer.allocate(8).putLong(value).array()

    @Test
    fun videoComesInOrderStartsAgainAfterATurnAndFallsBackToPictures() {
        val screen = Screen(packets = 3)
        val share = videoServer(screen).also { it.start() }
        try {
            val got = watch(share, 11) { out, sealer, n -> sealer.seal(count(n)).let { out.writeInt(it.size); out.write(it) } }
            assertEquals(listOf(3, 4, 4, 4, 4, 3, 4, 4, 4, 4, 1), got.map { it[0].toInt() })
            assertEquals(1080, JSONObject(String(got[0].copyOfRange(1, got[0].size))).getInt("width"))
            assertEquals(listOf(1, 2, 0, 0), got.subList(1, 5).map { it[1].toInt() })
            assertArrayEquals(byteArrayOf(2), got[4].copyOfRange(10, got[4].size))
            assertEquals(2, screen.closed.get())
        } finally { share.stop() }
    }

    @Test
    fun aPcMaySayNothingButItsCount() {
        for (bad in listOf<(com.cyclone.link.LinkCrypto.Sealer) -> ByteArray>({ it.seal(ByteArray(9)) }, { it.seal(count(99)) }, { ByteArray(36) })) {
            val screen = Screen(packets = 0)
            val share = videoServer(screen).also { it.start() }
            try {
                val got = watch(share, 500) { out, sealer, _ -> bad(sealer).let { out.writeInt(it.size); out.write(it) } }
                assertTrue("the phone hangs up", got.size < 500)
                assertEquals(1, screen.opened.get())
            } finally { share.stop() }
        }
    }

    @Test
    fun unknownOrLoggedOutPcsAndForgedSignaturesAreRefused() {
        val share = server(trusted = false)
        val port = share.start()
        try {
            assertEquals("NOT_TRUSTED", connectAsPc(port).first.getString("code"))
        } finally {
            share.stop()
        }
        val trusted = server(trusted = true)
        val port2 = trusted.start()
        try {
            assertEquals("BAD_SIGNATURE", connectAsPc(port2, tamper = true).first.getString("code"))
            assertEquals("NOT_TRUSTED", connectAsPc(port2, trustId = "trust-other").first.getString("code"))
        } finally {
            trusted.stop()
        }
    }

    @Test
    fun sealedRecordsCannotBeReplayedOrReordered() {
        val key = LanShareProtocol.hkdf(ByteArray(32) { 1 }, ByteArray(32) { 2 }, "test")
        val sealer = LanShareProtocol.sealer(key)
        val first = sealer.seal(byteArrayOf(1))
        val second = sealer.seal(byteArrayOf(2))
        val opener = LanShareProtocol.opener(key)
        assertArrayEquals(byteArrayOf(1), opener.open(first))
        assertTrue(runCatching { opener.open(first) }.isFailure)
        assertArrayEquals(byteArrayOf(2), LanShareProtocol.opener(key).let { fresh -> fresh.open(first); fresh.open(second) })
    }

    @Test
    fun hkdfMatchesTheSharedVector() {
        // Same vector is checked by the PC side (apps/device-gateway/tests/test_lan_share.py).
        val out = LanShareProtocol.hkdf("cyclone".toByteArray(), "salt".toByteArray(), "${LanShareProtocol.VERSION} phone->pc")
        assertEquals(HKDF_VECTOR, LanShareProtocol.b64(out))
    }

    companion object {
        const val HKDF_VECTOR = "m8as1vvqDP8l5-qa4kxJXIfbBQWBtkEUzw4OXxMYlbE"
    }

    @Test
    fun aVideoThatEndedBeforeItsFirstPictureIsTriedAgain() {
        val opened = java.util.concurrent.atomic.AtomicInteger()
        val source = object : LanShareServer.VideoSource {
            override fun open(longEdge: Int, fps: Int, bitrate: Int, watcher: LanShareServer.VideoWatcher): LanShareServer.VideoFeed {
                watcher.begun(1080, 2400)
                if (opened.incrementAndGet() == 2) watcher.packet(byteArrayOf(7), 0, config = false, key = true) else watcher.ended()
                return object : LanShareServer.VideoFeed { override fun quality(bitrate: Int) = Unit; override fun close() = Unit }
            }
        }
        val share = LanShareServer(trust = { LanShareProtocol.publicKeyB64(pcKey.public) }, identity = phone,
            frames = { after -> if (after < 1) LanShareServer.Frame(1, jpeg, 4, 8) else null },
            bindAddress = InetAddress.getLoopbackAddress(), preferredPort = 0, frameIntervalMs = 10, keepaliveMs = 5_000, video = source).also { it.start() }
        try {
            assertEquals(listOf(3, 3, 4), watch(share, 3) { _, _, _ -> }.map { it[0].toInt() })
        } finally { share.stop() }
    }
}
