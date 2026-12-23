package com.cyclone.link;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The keys and records of the link: P-256 for who is who and for a fresh secret per connection, HKDF-SHA256 for one key per
 * direction, AES-256-GCM with a counter for each record. Same as {@code telepathic_link/crypto.py} on the PC.
 */
public final class LinkCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();

    private LinkCrypto() {}

    public static String nonce() {
        byte[] value = new byte[16];
        RANDOM.nextBytes(value);
        return b64(value);
    }

    public static KeyPair newEphemeral() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String publicKeyB64(PublicKey key) {
        return b64(key.getEncoded());
    }

    public static PublicKey decodePublicKey(String value) throws GeneralSecurityException {
        byte[] bytes = unb64(value);
        if (bytes.length < 64 || bytes.length > 512) throw new IllegalArgumentException("public key size");
        return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(bytes));
    }

    /** What both sides sign: who they are, and the fresh values of this one connection. */
    public static String transcript(String version, String phoneId, String trustId, String phoneNonce, String pcNonce, String phoneEph, String pcEph) {
        return String.join("\n", version, phoneId, trustId, phoneNonce, pcNonce, phoneEph, pcEph);
    }

    public static boolean verify(String publicKey, String text, String signature) {
        try {
            Signature check = Signature.getInstance("SHA256withECDSA");
            check.initVerify(decodePublicKey(publicKey));
            check.update(text.getBytes(StandardCharsets.UTF_8));
            return check.verify(unb64(signature));
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    public static byte[] ecdh(PrivateKey own, PublicKey peer) throws GeneralSecurityException {
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(own);
        agreement.doPhase(peer, true);
        return agreement.generateSecret();
    }

    /** RFC 5869 HKDF with HMAC-SHA256. */
    public static byte[] hkdf(byte[] ikm, byte[] salt, String info, int length) {
        byte[] prk = hmac(salt, ikm);
        byte[] name = info.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[length];
        byte[] previous = new byte[0];
        for (int offset = 0, counter = 1; offset < length; counter++) {
            previous = hmac(prk, ByteBuffer.allocate(previous.length + name.length + 1).put(previous).put(name).put((byte) counter).array());
            int take = Math.min(previous.length, length - offset);
            System.arraycopy(previous, 0, out, offset, take);
            offset += take;
        }
        return out;
    }

    public static final class Keys {
        public final byte[] phoneToPc;
        public final byte[] pcToPhone;

        Keys(byte[] phoneToPc, byte[] pcToPhone) {
            this.phoneToPc = phoneToPc;
            this.pcToPhone = pcToPhone;
        }
    }

    public static Keys deriveKeys(byte[] sharedSecret, String transcript, String version) {
        byte[] salt = sha256(transcript.getBytes(StandardCharsets.UTF_8));
        return new Keys(hkdf(sharedSecret, salt, version + " phone->pc", 32), hkdf(sharedSecret, salt, version + " pc->phone", 32));
    }

    /** A 96-bit counter is the nonce; it never repeats within one connection's key. */
    public static final class Sealer {
        private final SecretKeySpec key;
        private final byte[] version;
        private long counter;

        public Sealer(byte[] key, String version) {
            this.key = new SecretKeySpec(key, "AES");
            this.version = version.getBytes(StandardCharsets.UTF_8);
        }

        public byte[] seal(byte[] plain) {
            byte[] iv = ByteBuffer.allocate(12).putInt(0).putLong(counter++).array();
            try {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
                cipher.updateAAD(version);
                byte[] sealed = cipher.doFinal(plain);
                return ByteBuffer.allocate(12 + sealed.length).put(iv).put(sealed).array();
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public static final class Opener {
        private final SecretKeySpec key;
        private final byte[] version;
        private long expected;

        public Opener(byte[] key, String version) {
            this.key = new SecretKeySpec(key, "AES");
            this.version = version.getBytes(StandardCharsets.UTF_8);
        }

        public byte[] open(byte[] sealed) throws GeneralSecurityException {
            if (sealed.length <= 28) throw new IllegalArgumentException("record too short");
            ByteBuffer head = ByteBuffer.wrap(sealed);
            if (head.getInt() != 0 || head.getLong() != expected) throw new IllegalArgumentException("out-of-order record");
            expected++;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, sealed, 0, 12));
            cipher.updateAAD(version);
            return cipher.doFinal(sealed, 12, sealed.length - 12);
        }
    }

    public static byte[] sha256(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String b64(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    public static byte[] unb64(String value) {
        return Base64.getUrlDecoder().decode(value);
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.length == 0 ? new byte[32] : key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
