package com.cyclone.mobile.share

import com.cyclone.link.LinkCrypto
import java.security.KeyPair
import java.security.PrivateKey
import java.security.PublicKey

/**
 * Wi-Fi screen share, AnyDesk-style: the phone streams its own screen to a PC it already trusts, with no USB/ADB.
 *
 * Handshake (JSON lines, each ≤ 4 KiB):
 *  1. phone → PC  {v, phoneId, phoneNonce, phoneEph}
 *  2. PC → phone  {trustId, pcNonce, pcEph, pcSig}        pcSig = PC identity key over the transcript
 *  3. phone → PC  {ok:true, phoneSig}                     phoneSig = phone identity key over the transcript
 * Both identity keys were exchanged when the owner tapped Allow ("Connect this PC?"); a PC the phone logged out is
 * refused. The ephemeral P-256 keys give a fresh ECDH secret per connection (forward secrecy); HKDF-SHA256 derives one
 * AES-256-GCM key per direction. Records after the handshake: 4-byte big-endian length + sealed payload; the payload's
 * first byte is its type ([TYPE_JPEG] frame or [TYPE_STATUS] JSON). The keys and records are the link's own ([LinkCrypto]). Nothing here can control the phone: the channel
 * carries pixels out, never taps in.
 *
 * Video: a PC that can show it adds {video:{codec:"avc", longEdge, fps}} to its answer, and a phone that will send it adds
 * {video:"avc"} to its own. [TYPE_VIDEO_START] is JSON with the size; [TYPE_VIDEO] is one byte of flags (1 = settings,
 * 2 = can be shown on its own), the time the screen was drawn (8 bytes, microseconds) and H.264. The PC answers with one
 * sealed record of 8 bytes: how many video records it has. That number is all a PC can say, and it only sets the quality.
 */
object LanShareProtocol {
    const val VERSION = "cyclone-lan-share-v1"
    const val MAX_LINE_BYTES = 4096
    const val MAX_RECORD_BYTES = 4 * 1024 * 1024
    const val TYPE_JPEG: Byte = 1
    const val TYPE_STATUS: Byte = 2
    const val TYPE_VIDEO_START: Byte = 3
    const val TYPE_VIDEO: Byte = 4

    fun nonce(): String = LinkCrypto.nonce()
    fun newEphemeral(): KeyPair = LinkCrypto.newEphemeral()
    fun publicKeyB64(key: PublicKey): String = LinkCrypto.publicKeyB64(key)
    fun decodePublicKey(value: String): PublicKey = LinkCrypto.decodePublicKey(value)
    fun transcript(phoneId: String, trustId: String, phoneNonce: String, pcNonce: String, phoneEph: String, pcEph: String): String =
        LinkCrypto.transcript(VERSION, phoneId, trustId, phoneNonce, pcNonce, phoneEph, pcEph)
    fun ecdh(privateKey: PrivateKey, peer: PublicKey): ByteArray = LinkCrypto.ecdh(privateKey, peer)
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, length: Int = 32): ByteArray = LinkCrypto.hkdf(ikm, salt, info, length)
    fun deriveKeys(sharedSecret: ByteArray, transcript: String): LinkCrypto.Keys = LinkCrypto.deriveKeys(sharedSecret, transcript, VERSION)
    fun sealer(key: ByteArray) = LinkCrypto.Sealer(key, VERSION)
    fun opener(key: ByteArray) = LinkCrypto.Opener(key, VERSION)
    fun b64(value: ByteArray): String = LinkCrypto.b64(value)
    fun unb64(value: String): ByteArray = LinkCrypto.unb64(value)
}
