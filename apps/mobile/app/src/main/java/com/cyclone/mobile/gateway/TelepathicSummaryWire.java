package com.cyclone.mobile.gateway;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Summary-only protocol. No transport, enrollment, permissions, or control. */
public final class TelepathicSummaryWire {
    private static final SecureRandom RNG = new SecureRandom();
    private final byte[] binding;
    private final long epoch;
    private final byte[] outgoing;
    private final byte[] incoming;
    public TelepathicSummaryWire(byte[] secret, byte[] binding, long epoch)
            throws java.security.GeneralSecurityException {
        if (secret.length != 32 || binding.length != 32 || epoch < 1)
            throw new IllegalArgumentException("Invalid approved pair");
        this.binding = binding.clone();
        this.epoch = epoch;
        outgoing = key(secret, "run");
        incoming = key(secret, "ack");
    }
    boolean isFor(String pair, long requestedEpoch) {
        if (epoch != requestedEpoch || pair == null || pair.length() != 64) return false;
        int diff = 0;
        for (int i = 0; i < binding.length; i++) {
            int v = binding[i] & 255;
            diff |= pair.charAt(i * 2) ^ "0123456789abcdef".charAt(v >>> 4);
            diff |= pair.charAt(i * 2 + 1) ^ "0123456789abcdef".charAt(v & 15);
        }
        return diff == 0;
    }
    private byte[] key(byte[] shared, String direction) throws java.security.GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(binding, "HmacSHA256"));
        byte[] prk = mac.doFinal(shared);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(("cyclone.telepathic.v1/" + direction + "/" + epoch).getBytes(StandardCharsets.US_ASCII));
        return mac.doFinal(new byte[] {1});
    }
    private byte[] aad(int kind) {
        return ByteBuffer.allocate(42).put((byte) 1).put((byte) kind).put(binding).putLong(epoch).array();
    }
    private static byte[] crypt(int mode, byte[] key, byte[] nonce, byte[] header, byte[] body)
            throws java.security.GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(header);
        return cipher.doFinal(body);
    }
    public byte[] seal(UUID run, long revision, int state, long elapsedMillis)
            throws java.security.GeneralSecurityException {
        if (revision < 1 || state < 1 || state > 4 || elapsedMillis < 0 || elapsedMillis > 86400000)
            throw new IllegalArgumentException("Invalid summary");
        byte[] nonce = new byte[12], head = aad(1);
        RNG.nextBytes(nonce);
        byte[] plain = ByteBuffer.allocate(33).putLong(run.getMostSignificantBits())
                .putLong(run.getLeastSignificantBits()).putLong(revision).put((byte) state)
                .putLong(elapsedMillis).array();
        return ByteBuffer.allocate(103).put(head).put(nonce)
                .put(crypt(Cipher.ENCRYPT_MODE, outgoing, nonce, head, plain)).array();
    }
    public boolean acknowledges(byte[] ack, UUID run, long revision)
            throws java.security.GeneralSecurityException {
        if (ack.length != 94 || !java.security.MessageDigest.isEqual(aad(2), java.util.Arrays.copyOf(ack, 42)))
            return false;
        byte[] clear = crypt(Cipher.DECRYPT_MODE, incoming, java.util.Arrays.copyOfRange(ack,42,54),
                aad(2), java.util.Arrays.copyOfRange(ack,54,94));
        ByteBuffer b = ByteBuffer.wrap(clear);
        return b.getLong()==run.getMostSignificantBits() && b.getLong()==run.getLeastSignificantBits()
                && b.getLong()==revision;
    }
}
