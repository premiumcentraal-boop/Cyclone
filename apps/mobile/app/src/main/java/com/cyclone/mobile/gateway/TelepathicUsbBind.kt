package com.cyclone.mobile.gateway

import android.app.Activity
import android.content.Context
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec

/** Summary-only enrollment on an already authenticated gateway. No WAN operation,
 * persisted PC session bearer, input capability, or automatic retry.
 */
internal object TelepathicUsbBind {
    private val lock = Any()
    private val random = SecureRandom()
    private data class Pending(
        val trustId: String,
        val sessionId: String,
        val token: String,
        val epoch: Long,
        val expires: Long,
        val challenge: ByteArray,
        val consent: ByteArray,
        val phone: KeyPair,
        val pc: ECPublicKey,
        var reviewing: Boolean = false,
        var response: ByteArray? = null,
    )
    private var pending: Pending? = null
    private fun now() = System.currentTimeMillis() / 1000
    private fun reject(): Nothing =
        throw GatewayProtocolException("TELEPATHIC_BIND_DENIED", "Reopen the selected PC's USB summary review.")
    private fun decode(s: String, length: Int): ByteArray {
        if (s.length > (length+2)*2 || !s.matches(Regex("[A-Za-z0-9_-]+"))) reject()
        val out=runCatching { GatewayTrustCrypto.decodeBase64Url(s) }.getOrNull() ?: reject()
        if (out.isEmpty() || out.size > length) reject()
        return out
    }
    private fun prune() { if ((pending?.expires ?: 0) <= now()) pending=null }
    private fun active(context: Context, token: String): GatewayTrustedSession =
        GatewayV33TrustManager.authenticateSession(context,token) ?: reject()
    private fun current(context: Context,token: String,args: JSONObject): Pending {
        prune()
        val run=pending ?: reject()
        val session=active(context,token)
        if(run.trustId!=session.trustId || run.sessionId!=session.sessionId ||
            run.epoch!=session.generation || run.token!=token ||
            args.optString("challenge")!=GatewayTrustCrypto.encodeBase64Url(run.challenge)) reject()
        return run
    }
    fun begin(context: Context,token: String,args: JSONObject): JSONObject = synchronized(lock) {
        prune()
        if (pending!=null || args.length()!=1 || !args.has("pcEphemeral")) reject()
        val session=active(context,token)
        val offer=decode(args.optString("pcEphemeral"),128)
        val pub=KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(offer)) as? ECPublicKey ?: reject()
        val phone=KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val run=Pending(session.trustId,session.sessionId,token,session.generation,now()+60,
            ByteArray(32).also(random::nextBytes),ByteArray(16).also(random::nextBytes),phone,pub)
        pending=run
        JSONObject().put("trustId",run.trustId).put("epoch",run.epoch).put("expires",run.expires)
            .put("challenge",GatewayTrustCrypto.encodeBase64Url(run.challenge))
            .put("consent",GatewayTrustCrypto.encodeBase64Url(run.consent))
            .put("phoneEphemeral",GatewayTrustCrypto.encodeBase64Url(run.phone.public.encoded))
    }
    fun canReview(context: Context,trustId: String): Boolean = synchronized(lock){
        prune()
        val run=pending
        run!=null && run.trustId==trustId && !run.reviewing && run.response==null &&
            GatewayV33TrustManager.authenticateSession(context,run.token)?.sessionId==run.sessionId
    }
    fun review(activity: Activity,trustId: String) {
        val run=synchronized(lock) {
            if(!canReview(activity,trustId))return
            (pending ?: return).also { it.reviewing=true }
        }
        runCatching {
            GatewayV33TrustManager.reviewTelepathicSync(activity,run.token,run.epoch,run.expires,
                run.challenge,run.consent,run.phone,run.pc) { signature ->
                synchronized(lock) {
                    if(pending===run && now()<run.expires && signature!=null)run.response=signature
                    else if(pending===run)pending=null
                }
            }
        }.onFailure { synchronized(lock) { if(pending===run)pending=null } }
    }
    fun status(context: Context,token: String,args: JSONObject): JSONObject = synchronized(lock) {
        if(args.length()!=1)reject()
        val run=current(context,token,args)
        val proof=run.response
        if(proof!=null)JSONObject().put("phoneSignature",GatewayTrustCrypto.encodeBase64Url(proof))
        else JSONObject().put("pending",true)
    }
    fun complete(context: Context,token: String,args: JSONObject): JSONObject = synchronized(lock) {
        if(args.length()!=2 || !args.has("pcSignature"))reject()
        val run=current(context,token,args)
        val proof=run.response ?: reject()
        val pc=decode(args.optString("pcSignature"),96)
        pending=null
        val binding=GatewayV33TrustManager.completeTelepathicSync(context,token,run.epoch,run.expires,run.challenge,
            run.consent,run.phone,run.pc,proof,pc)
        JSONObject().put("pairedSummaryKeys",true).put("binding",GatewayTrustCrypto.encodeBase64Url(binding))
            .put("networkSyncEnabled",false)
    }
}
