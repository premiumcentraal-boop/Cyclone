package com.cyclone.mobile.link

import com.cyclone.mobile.share.LanShareProtocol
import com.cyclone.mobile.share.LanShareServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import java.security.KeyPair
import java.security.Signature
import java.util.concurrent.CopyOnWriteArrayList

class LinkServerTest {
    private val phoneKey = LanShareProtocol.newEphemeral()
    private val pcKey = LanShareProtocol.newEphemeral()
    @Volatile private var trusted = true
    private val seen = CopyOnWriteArrayList<String>()
    private val server = LinkServer(
        trust = { id -> if (trusted && id == "trust-1") LanShareProtocol.publicKeyB64(pcKey.public) else null },
        identity = object : LanShareServer.PhoneSigner {
            override val phoneId = "phone-abc"
            override fun sign(transcript: String) = sign(phoneKey, transcript)
        },
        onLine = { trustId, line -> seen += "$trustId $line"; JSONObject().put("id", JSONObject(line).getString("id")).put("ok", true).toString() },
        bindAddress = InetAddress.getLoopbackAddress(), preferredPort = 0, handshakeMs = 400,
    ).also { it.start() }

    @After fun close() = server.stop()

    private fun sign(pair: KeyPair, text: String): String = Signature.getInstance("SHA256withECDSA").run {
        initSign(pair.private); update(text.toByteArray()); LanShareProtocol.b64(sign())
    }

    private inner class Pc(trustId: String = "trust-1", version: String = LinkServer.VERSION, key: KeyPair = pcKey) {
        val socket = Socket(InetAddress.getLoopbackAddress(), server.port).apply { soTimeout = 3_000 }
        val input = DataInputStream(socket.getInputStream())
        val output = DataOutputStream(socket.getOutputStream())
        val reply: JSONObject
        private val sealer: LanShareProtocol.Sealer
        private val opener: LanShareProtocol.Opener

        init {
            val hello = line()
            val own = LanShareProtocol.newEphemeral(); val nonce = LanShareProtocol.nonce(); val pub = LanShareProtocol.publicKeyB64(own.public)
            val text = LanShareProtocol.transcript("phone-abc", trustId, hello.getString("phoneNonce"), nonce, hello.getString("phoneEph"), pub, version)
            output.write((JSONObject().put("trustId", trustId).put("pcNonce", nonce).put("pcEph", pub).put("pcSig", sign(key, text)).toString() + "\n").toByteArray())
            reply = line()
            val keys = LanShareProtocol.deriveKeys(LanShareProtocol.ecdh(own.private, LanShareProtocol.decodePublicKey(hello.getString("phoneEph"))), text, version)
            sealer = LanShareProtocol.Sealer(keys.pcToPhone, version); opener = LanShareProtocol.Opener(keys.phoneToPc, version)
        }

        fun line(): JSONObject {
            val out = StringBuilder()
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; out.append(c.toChar()) }
            return JSONObject(out.toString())
        }

        fun ask(id: String): String? = runCatching {
            val sealed = sealer.seal(JSONObject().put("id", id).toString().toByteArray())
            output.writeInt(sealed.size); output.write(sealed); output.flush()
            JSONObject(String(opener.open(ByteArray(input.readInt()).also(input::readFully)))).getString("id")
        }.getOrNull()
    }

    @Test
    fun aTrustedPcAsksManyThingsOverOneConnection() {
        val pc = Pc()
        assertTrue(pc.reply.getBoolean("ok"))
        assertEquals(listOf("a", "b", "c"), listOf("a", "b", "c").map { pc.ask(it) })
        assertEquals(setOf("trust-1"), server.connectedPcs())
    }

    @Test
    fun strangersAndAScreenShareSignatureGetNothing() {
        assertEquals("NOT_TRUSTED", Pc(trustId = "other").reply.getString("code"))
        assertEquals("BAD_SIGNATURE", Pc(key = LanShareProtocol.newEphemeral()).reply.getString("code"))
        assertEquals("BAD_SIGNATURE", Pc(version = LanShareProtocol.VERSION).reply.getString("code"))
        assertTrue(seen.isEmpty())
    }

    @Test
    fun aRemovedPcIsCutOffAtOnceAndCannotReturn() {
        val pc = Pc()
        assertEquals("a", pc.ask("a"))
        trusted = false
        server.drop("trust-1")
        assertNull(pc.ask("b"))
        assertEquals("NOT_TRUSTED", Pc().reply.getString("code"))
        assertEquals(1, seen.size)
    }

    @Test
    fun removalHoldsEvenIfNobodyClosedTheConnection() {
        val pc = Pc()
        pc.ask("a"); trusted = false
        assertNull(pc.ask("b")); assertNull(pc.ask("c"))
        assertTrue("nothing runs after removal", seen.none { it.contains("\"b\"") || it.contains("\"c\"") })
    }

    @Test
    fun aReconnectReplacesTheOldConnection() {
        val old = Pc(); old.ask("a")
        val new = Pc()
        assertEquals("b", new.ask("b"))
        assertNull(old.ask("c"))
    }

    @Test
    fun silentStrangersDoNotBlockThePc() {
        val idle = List(4) { Socket(InetAddress.getLoopbackAddress(), server.port) }
        Thread.sleep(700)
        assertEquals("a", Pc().ask("a"))
        idle.forEach { it.close() }
    }
}
