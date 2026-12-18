package com.cyclone.mobile.gateway

import org.junit.Assert.*
import org.junit.Test

class Gateway51PresentationTest {
    private val ready = GatewayFacts51(true, true, true, false, false, 0, "UNPAIRED", 0, false)
    private fun phase(f: GatewayFacts51 = ready, review: GatewayReview51? = null, event: GatewayViewPhase? = null) =
        GatewayPresentation51.state(f, review, event).phase

    @Test fun cableIsNotTrustAndTrustIsNotAConnection() {
        assertEquals(GatewayViewPhase.READY, phase(ready.copy(transport = true)))
        assertEquals(GatewayViewPhase.PAIRED, phase(ready.copy(paired = 1, transport = true)))
        assertEquals(GatewayViewPhase.PAIRED, phase(ready.copy(paired = 1, sessions = 1)))
        assertEquals(GatewayViewPhase.CONNECTED, phase(ready.copy(paired = 1, sessions = 1, transport = true)))
        assertEquals(GatewayViewPhase.ALLOWED, phase(event = GatewayViewPhase.ALLOWED))
    }
    @Test fun actualRequestIsProminentEvenWhenAnotherPcIsConnected() {
        val p = GatewayReview51("Study PC", "123 456", 30_000)
        assertEquals(GatewayViewPhase.REVIEW, phase(ready.copy(paired = 1, sessions = 1, transport = true), p, GatewayViewPhase.REJECTED))
        val legacy = p.copy(label = "", matchingDigits = null, legacy = true)
        assertEquals(GatewayViewPhase.QR_REVIEW, phase(ready, legacy))
        assertTrue(GatewayPresentation51.state(ready, legacy, null).detail.contains("not a six-digit match"))
    }
    @Test fun setupLossRefusalRevocationAndExpiryAreDifferent() {
        assertEquals(GatewayViewPhase.OFF, phase(ready.copy(enabled = false)))
        assertEquals(GatewayViewPhase.OFF, phase(ready.copy(enabled = false, transport = true, sessions = 1, paired = 1)))
        assertEquals(GatewayViewPhase.BRIDGE, phase(ready.copy(listening = false)))
        assertEquals(GatewayViewPhase.BRIDGE, phase(ready.copy(failed = true)))
        assertEquals(GatewayViewPhase.REPAIR, phase(ready.copy(control = false, needsRepair = true)))
        assertEquals(GatewayViewPhase.REJECTED, phase(ready.copy(trust = "REJECTED")))
        assertEquals(GatewayViewPhase.REVOKED, phase(ready.copy(trust = "REVOKED")))
        assertEquals(GatewayViewPhase.PAIRED, phase(ready.copy(trust = "REVOKED", paired = 1)))
        assertEquals(GatewayViewPhase.EXPIRED, phase(event = GatewayViewPhase.EXPIRED))
        assertEquals(GatewayViewPhase.UNAVAILABLE, phase(ready.copy(transport = true, sessions = 1, paired = 1), event = GatewayViewPhase.UNAVAILABLE))
    }

    private val nonce = "synthetic-legacy-qr-nonce"
    @Test fun previewOnlyUntilNativeAllowAndOnlyOneCompletion() {
        var clock = 1_000L
        val engine = DesktopPairingEngine(nowMs = { clock })
        val c = engine.begin("isolated", nonce)
        assertEquals(c.expiresAtMs, engine.reviewQr(c.challengeId, nonce))
        assertSame(DesktopQrPairingCompletion.Pending, engine.completeQr(c.challengeId,"isolated",nonce))
        assertTrue(engine.approveQr(c.challengeId, nonce))
        assertNull(engine.reviewQr(c.challengeId, nonce))
        assertSame(DesktopQrPairingCompletion.Success, engine.completeQr(c.challengeId, "isolated", nonce))
        assertFalse(engine.approveQr(c.challengeId, nonce))
        assertEquals(DesktopQrPairingCompletion.Failure(DesktopPairingFailure.REPLAY), engine.completeQr(c.challengeId,"isolated",nonce))
    }
    @Test fun denyAndTimeoutDoNotPair() {
        var clock = 1_000L
        val engine = DesktopPairingEngine(nowMs = { clock })
        val c = engine.begin("isolated", nonce)
        assertTrue(engine.declineQr(c.challengeId, nonce))
        assertNull(engine.reviewQr(c.challengeId, nonce))
        assertFalse(engine.approveQr(c.challengeId, nonce))
        val fresh = engine.begin("isolated", nonce)
        assertNotNull(engine.reviewQr(fresh.challengeId, nonce))
        clock = fresh.expiresAtMs + 1
        assertNull(engine.reviewQr(fresh.challengeId, nonce))
        assertFalse(engine.approveQr(fresh.challengeId, nonce))
        assertEquals(DesktopQrPairingCompletion.Failure(DesktopPairingFailure.EXPIRED), engine.completeQr(fresh.challengeId,"isolated",nonce))
    }
    @Test fun replacingTheOfferDoesNotApplyAnOldDecisionToTheNewOne() {
        val engine = DesktopPairingEngine()
        val old = engine.begin("old", nonce)
        val newer = engine.begin("new", nonce)
        assertFalse(engine.declineQr(old.challengeId, nonce))
        assertFalse(engine.approveQr(old.challengeId, nonce))
        assertNull(engine.reviewQr(newer.challengeId, "different-local-fixture"))
        assertNotNull(engine.reviewQr(newer.challengeId, nonce))
        assertSame(DesktopQrPairingCompletion.Pending, engine.completeQr(newer.challengeId, "new", nonce))
    }
}
