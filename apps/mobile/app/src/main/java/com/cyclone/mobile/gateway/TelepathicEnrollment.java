package com.cyclone.mobile.gateway;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.util.Arrays;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Sync-only enrollment protocol; no endpoint or permissions. */
public final class TelepathicEnrollment {
    private static final byte[] DOMAIN=ascii("cyclone.telepathic.enrollment.sync-only.v1\0");
    private static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    private static byte[] encode(ECPublicKey key) throws GeneralSecurityException {
        AlgorithmParameters std=AlgorithmParameters.getInstance("EC");
        std.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec expect=std.getParameterSpec(ECParameterSpec.class),got=key.getParams();
        if (!got.getCurve().equals(expect.getCurve()) || !got.getGenerator().equals(expect.getGenerator()) ||
            !got.getOrder().equals(expect.getOrder()) || got.getCofactor()!=expect.getCofactor())
            throw new GeneralSecurityException("wrong agreement curve");
        return key.getEncoded();
    }
    public static byte[] transcript(ECPublicKey[] identitiesAndOffers,long epoch,long expiry,
                                    byte[] challenge,byte[] consent,long now) throws GeneralSecurityException {
        if (identitiesAndOffers.length!=4 || epoch<1 || now<0 || expiry<=now || expiry-now>120 ||
              challenge.length!=32 || consent.length!=16)
            throw new GeneralSecurityException("expired or invalid pending request");
        byte[][] keys=new byte[4][];
        int size=DOMAIN.length+64;
        for(int i=0;i<4;i++){
            keys[i]=encode(identitiesAndOffers[i]);
            for(int j=0;j<i;j++)if(Arrays.equals(keys[i],keys[j]))throw new GeneralSecurityException("roles must use distinct keys");
            size+=2+keys[i].length;
        }
        ByteBuffer b=ByteBuffer.allocate(size).put(DOMAIN).putLong(epoch).putLong(expiry).put(challenge).put(consent);
        for(byte[] key:keys)b.putShort((short)key.length).put(key);
        return b.array();
    }
    public static byte[] signatureInput(boolean phone,byte[] transcript){
        byte[] role=ascii(phone?"phone\0":"pc\0");
        return ByteBuffer.allocate(role.length+transcript.length).put(role).put(transcript).array();
    }
    private static void verify(ECPublicKey key,boolean phone,byte[] tx,byte[] signature) throws GeneralSecurityException {
        Signature verifier=Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(key);verifier.update(signatureInput(phone,tx));
        if(!verifier.verify(signature))throw new GeneralSecurityException("wrong pairing signature");
    }
    @FunctionalInterface public interface Consume {
        boolean checkedConsume(byte[] binding,long expiry) throws GeneralSecurityException;
    }
    public static byte[] completePhone(ECPublicKey[] keys,KeyPair phoneEphemeral,long epoch,long expires,
            byte[] challenge,byte[] consent,long now,byte[] phoneSig,byte[] pcSig,Consume consume) throws GeneralSecurityException {
        byte[] tx=transcript(keys,epoch,expires,challenge,consent,now);
        if (!MessageDigest.isEqual(encode(keys[2]),phoneEphemeral.getPublic().getEncoded()))
             throw new GeneralSecurityException("wrong local agreement key");
        verify(keys[0],true,tx,phoneSig);verify(keys[1],false,tx,pcSig);
        KeyAgreement ka=KeyAgreement.getInstance("ECDH");
        ka.init(phoneEphemeral.getPrivate());ka.doPhase(keys[3],true);
        byte[] material=ka.generateSecret(), binding=MessageDigest.getInstance("SHA-256").digest(tx);
        Mac mac=Mac.getInstance("HmacSHA256");
        try {
            mac.init(new SecretKeySpec(binding,"HmacSHA256"));
            byte[] prk=mac.doFinal(material);
            try {
                mac.init(new SecretKeySpec(prk,"HmacSHA256"));mac.update(DOMAIN);mac.update(ascii("summary-root"));
                if(!consume.checkedConsume(binding,expires))throw new GeneralSecurityException("consent unavailable");
                return mac.doFinal(new byte[]{1});
            } finally {Arrays.fill(prk,(byte)0);}
        } finally {Arrays.fill(material,(byte)0);}
    }
}
