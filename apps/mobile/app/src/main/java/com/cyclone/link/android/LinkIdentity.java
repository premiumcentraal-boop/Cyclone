package com.cyclone.link.android;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import com.cyclone.link.LinkCrypto;
import com.cyclone.link.LinkServer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.spec.ECGenParameterSpec;

/** This phone's own key for the link, made in and never leaving Android's key store. For an app without one of its own. */
public final class LinkIdentity implements LinkServer.Signer {
    private final String alias;
    private final String publicKey;

    public LinkIdentity(String alias) throws GeneralSecurityException, java.io.IOException {
        this.alias = alias;
        Certificate certificate = keys().getCertificate(alias);
        if (certificate == null) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build());
            generator.generateKeyPair();
            certificate = keys().getCertificate(alias);
        }
        publicKey = LinkCrypto.publicKeyB64(certificate.getPublicKey());
    }

    private static KeyStore keys() throws GeneralSecurityException, java.io.IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }

    public String publicKey() {
        return publicKey;
    }

    @Override
    public String phoneId() {
        return LinkCrypto.b64(LinkCrypto.sha256(LinkCrypto.unb64(publicKey)));
    }

    @Override
    public String sign(String transcript) {
        try {
            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initSign((PrivateKey) keys().getKey(alias, null));
            signature.update(transcript.getBytes(StandardCharsets.UTF_8));
            return LinkCrypto.b64(signature.sign());
        } catch (GeneralSecurityException | java.io.IOException e) {
            throw new IllegalStateException("This phone's link key can't be used", e);
        }
    }
}
