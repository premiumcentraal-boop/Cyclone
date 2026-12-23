package com.cyclone.link

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.Signature

class LinkPairingTest {
    private var now = 1_000L
    private var kept: String? = null
    private val phoneKey = LinkCrypto.newEphemeral()
    private val pcKey = LinkCrypto.newEphemeral()
    private val identity = object : LinkServer.Signer {
        override fun phoneId() = "phone-1"
        override fun sign(transcript: String) = sign(phoneKey, transcript)
    }
    private val pairing = pairing()

    private fun pairing() = LinkPairing("test-link-v1", identity, LinkCrypto.publicKeyB64(phoneKey.public), object : LinkPairing.Store {
        override fun read() = kept
        override fun write(json: String) { kept = json }
    }) { now }

    private fun sign(pair: KeyPair, text: String): String = Signature.getInstance("SHA256withECDSA").run {
        initSign(pair.private); update(text.toByteArray()); LinkCrypto.b64(sign())
    }

    private fun ask(op: String, args: JSONObject) = JSONObject(pairing.handle(JSONObject().put("id", "1").put("op", op).put("args", args).toString()))
    private fun code(answer: JSONObject) = answer.optJSONObject("error")?.getString("code")

    private inner class Pc(private val key: KeyPair = pcKey) {
        private val nonce = LinkCrypto.nonce()
        private val pub = LinkCrypto.publicKeyB64(key.public)
        val begun = ask(LinkPairing.BEGIN, JSONObject().put("pcName", "Studio PC").put("pcKey", pub).put("pcNonce", nonce))
        private val told = begun.optJSONObject("result")
        val trustId get() = told!!.getString("trustId")
        val text get() = listOf("test-link-v1/pair", "phone-1", told!!.getString("phoneKey"), trustId, pub, nonce, told.getString("phoneNonce")).joinToString("\n")
        fun complete(signer: KeyPair = key) = ask(LinkPairing.COMPLETE, JSONObject().put("trustId", trustId).put("pcSig", sign(signer, text)))
    }

    @Test
    fun aPcIsPairedOnlyAfterTheOwnerAllowsIt() {
        val pc = Pc()
        assertEquals("PHONE_CONFIRMATION_REQUIRED", code(pc.complete()))
        assertTrue(pairing.pcs().isEmpty())
        val question = pairing.question()!!
        assertEquals("Studio PC", question.pcName)
        assertEquals(LinkPairing.digits(pc.text), question.digits)
        assertTrue(pairing.decide(question, true))
        val done = pc.complete().getJSONObject("result")
        val word = done.getString("auth")
        assertEquals(pc.trustId, pairing.ownerOf(word))
        assertFalse("the word itself is never kept", kept!!.contains(word))
        assertTrue(LinkCrypto.verify(LinkCrypto.publicKeyB64(phoneKey.public),
            pc.text + "\n" + LinkCrypto.b64(LinkCrypto.sha256(word.toByteArray())), done.getString("phoneSig")))
        assertEquals("a finished question is finished", "TRUST_EXPIRED", code(pc.complete()))
        assertEquals("still paired after a restart of the app", pc.trustId, pairing().ownerOf(word))
        pairing.remove(pc.trustId)
        assertNull(pairing.ownerOf(word))
        assertNull(pairing.activePcPublicKey(pc.trustId))
    }

    @Test
    fun aDeniedExpiredOrForgedRequestPairsNothing() {
        val denied = Pc()
        assertTrue(pairing.decide(pairing.question(), false))
        assertEquals("TRUST_REJECTED", code(denied.complete()))
        val late = Pc()
        val question = pairing.question()!!
        now += LinkPairing.LASTS_MS
        assertNull(pairing.question())
        assertFalse(pairing.decide(question, true))
        assertEquals("TRUST_EXPIRED", code(late.complete()))
        val forged = Pc()
        assertTrue(pairing.decide(pairing.question(), true))
        assertEquals("AUTH_SIGNATURE_INVALID", code(forged.complete(LinkCrypto.newEphemeral())))
        assertTrue(pairing.pcs().isEmpty())
        assertNull(pairing.ownerOf(""))
    }

    @Test
    fun aSecondRequestNeverReplacesTheOneOnTheScreen() {
        val first = Pc()
        val shown = pairing.question()
        assertEquals("PAIRING_BUSY", code(Pc(LinkCrypto.newEphemeral()).begun))
        assertTrue(shown === pairing.question())
        pairing.decide(shown, true)
        assertNotNull(first.complete().optJSONObject("result"))
        val again = Pc()
        pairing.decide(pairing.question(), true)
        again.complete()
        assertEquals("the same PC again replaces its old pairing", listOf(again.trustId), pairing.pcs().map { it.trustId })
    }

    @Test
    fun onlyFourPcsAndDamagedStorageTrustsNobody() {
        repeat(LinkPairing.MAX_PCS) { val pc = Pc(LinkCrypto.newEphemeral()); pairing.decide(pairing.question(), true); pc.complete() }
        assertEquals("TOO_MANY_PCS", code(Pc(LinkCrypto.newEphemeral()).begun))
        kept = "not json"
        assertTrue(pairing.pcs().isEmpty())
        assertNull(pairing.activePcPublicKey("x"))
    }

    @Test
    fun bothSidesShowTheSameDigits() {
        assertEquals(VECTOR, LinkPairing.digits("cyclone\ntest"))
    }

    private companion object { const val VECTOR = "050202" }
}
