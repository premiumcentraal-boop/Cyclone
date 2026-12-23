package com.cyclone.mobile.link

import com.cyclone.link.*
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
    private val phoneKey = LinkCrypto.newEphemeral()
    private val pcKey = LinkCrypto.newEphemeral()
    @Volatile private var trusted = true
    private val seen = CopyOnWriteArrayList<String>()
    private val server = LinkServer(LinkServer.Config().apply {
        version = PhoneLinkRuntime.VERSION
        trust = LinkServer.Trust { id -> if (trusted && id == "trust-1") LinkCrypto.publicKeyB64(pcKey.public) else null }
        identity = object : LinkServer.Signer {
            override fun phoneId() = "phone-abc"
            override fun sign(transcript: String) = sign(phoneKey, transcript)
        }
        onLine = java.util.function.BiFunction { trustId, line -> seen += "$trustId $line"; JSONObject().put("id", JSONObject(line).getString("id")).put("ok", true).toString().let { if (line.contains("raw")) LinkAnswer(it, RAW) else LinkAnswer(it) } }
        bindAddress = InetAddress.getLoopbackAddress()
        handshakeMs = 400
    }).also { it.start() }

    @After fun close() = server.stop()

    private fun sign(pair: KeyPair, text: String): String = Signature.getInstance("SHA256withECDSA").run {
        initSign(pair.private); update(text.toByteArray()); LinkCrypto.b64(sign())
    }

    private inner class Pc(trustId: String = "trust-1", version: String = PhoneLinkRuntime.VERSION, key: KeyPair = pcKey, lane: String = "") {
        val socket = Socket(InetAddress.getLoopbackAddress(), server.port()).apply { soTimeout = 3_000 }
        val input = DataInputStream(socket.getInputStream())
        val output = DataOutputStream(socket.getOutputStream())
        val reply: JSONObject
        private val sealer: LinkCrypto.Sealer
        private val opener: LinkCrypto.Opener

        init {
            val hello = line()
            val own = LinkCrypto.newEphemeral(); val nonce = LinkCrypto.nonce(); val pub = LinkCrypto.publicKeyB64(own.public)
            val text = LinkCrypto.transcript(version, "phone-abc", trustId, hello.getString("phoneNonce"), nonce, hello.getString("phoneEph"), pub)
            output.write((JSONObject().put("trustId", trustId).put("pcNonce", nonce).put("pcEph", pub).put("pcSig", sign(key, text)).put("lane", lane).toString() + "\n").toByteArray())
            reply = line()
            val keys = LinkCrypto.deriveKeys(LinkCrypto.ecdh(own.private, LinkCrypto.decodePublicKey(hello.getString("phoneEph"))), text, version)
            sealer = LinkCrypto.Sealer(keys.pcToPhone, version); opener = LinkCrypto.Opener(keys.phoneToPc, version)
        }

        fun line(): JSONObject {
            val out = StringBuilder()
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; out.append(c.toChar()) }
            return JSONObject(out.toString())
        }

        fun ask(id: String): String? = answer(id)?.let { JSONObject(String(it).substringBefore('\n')).getString("id") }

        fun answer(id: String): ByteArray? = runCatching {
            val sealed = sealer.seal(JSONObject().put("id", id).toString().toByteArray())
            output.writeInt(sealed.size); output.write(sealed); output.flush()
            opener.open(ByteArray(input.readInt()).also(input::readFully))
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
    fun theDataLaneIsItsOwnConnectionAndEndsWithThePc() {
        val commands = Pc(); commands.ask("a")
        val data = Pc(version = PhoneLinkRuntime.VERSION + "/data", lane = "data")
        assertEquals("b", data.ask("b"))
        assertEquals("the lanes live side by side", "c", commands.ask("c"))
        assertEquals(setOf("trust-1"), server.connectedPcs())
        server.drop("trust-1")
        assertNull(data.ask("d")); assertNull(commands.ask("e"))
    }

    @Test
    fun aSignatureForOneLaneDoesNotOpenAnother() {
        assertEquals("BAD_SIGNATURE", Pc(lane = "data").reply.getString("code"))
        assertEquals("BAD_SIGNATURE", Pc(version = PhoneLinkRuntime.VERSION + "/data").reply.getString("code"))
        assertEquals("BAD_HELLO", Pc(version = PhoneLinkRuntime.VERSION + "/other", lane = "other").reply.getString("code"))
    }

    @Test
    fun rawBytesFollowTheLineUnchanged() {
        val answer = Pc().answer("raw")!!
        val end = answer.indexOf('\n'.code.toByte())
        assertEquals("raw", JSONObject(String(answer, 0, end)).getString("id"))
        org.junit.Assert.assertArrayEquals(RAW, answer.copyOfRange(end + 1, answer.size))
    }

    @Test
    fun strangersAndAScreenShareSignatureGetNothing() {
        assertEquals("NOT_TRUSTED", Pc(trustId = "other").reply.getString("code"))
        assertEquals("BAD_SIGNATURE", Pc(key = LinkCrypto.newEphemeral()).reply.getString("code"))
        assertEquals("BAD_SIGNATURE", Pc(version = com.cyclone.mobile.share.LanShareProtocol.VERSION).reply.getString("code"))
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
        val idle = List(4) { Socket(InetAddress.getLoopbackAddress(), server.port()) }
        Thread.sleep(700)
        assertEquals("a", Pc().ask("a"))
        idle.forEach { it.close() }
    }

    private companion object {
        val RAW = ByteArray(300) { (it % 256).toByte() }   // newlines and zeros included
    }
}
