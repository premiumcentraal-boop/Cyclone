package com.cyclone.mobile.gateway;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Telepathic summary-only enrollment over an opaque mailbox. P-256 enrollment and
 * the summary root are the same reviewed primitives as USB. The invite is an
 * out-of-band 256-bit capability; the six digits are comparison only.
 *
 * The relay receives independently derived bearer tokens, never the invitation
 * secret, transcript, identity fields, consent or resulting summary root.
 */
public final class TelepathicDistance {
    public static final String LINK = "cyclone://telepathic-summary#";
    public static final long EPOCH = 1;
    public static final long TTL_SECONDS = 300;
    private static final String DOMAIN = "cyclone.distance.v1";
    private static final String LABEL = "[A-Za-z0-9][A-Za-z0-9 ._-]{0,47}";
    private static final Set<String> STAGES = Set.of("join", "pc-proof", "phone-ok", "pc-ok");
    private static final Pattern INVITE = Pattern.compile(
        "\\{\"exp\":([1-9][0-9]{0,11}),\"pc\":\"("+LABEL+")\",\"pcEph\":\"([A-Za-z0-9_-]{80,160})\","
        +"\"pcKey\":\"([A-Za-z0-9_-]{80,160})\",\"relay\":\"(https://[a-z0-9.:-]{1,253})\","
        +"\"scope\":\"summary-only\",\"secret\":\"([A-Za-z0-9_-]{43})\",\"sid\":\"([0-9a-f]{32})\",\"v\":1\\}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private TelepathicDistance() {}

    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }
    static String wire(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    static byte[] unwire(String s, int low, int high) throws GeneralSecurityException {
        if (s == null || !s.matches("[A-Za-z0-9_-]{1,"+(high*2)+"}")) throw invalid();
        try {
            byte[] b = Base64.getUrlDecoder().decode(s);
            if (b.length < low || b.length > high || !wire(b).equals(s)) throw invalid();
            return b;
        } catch (IllegalArgumentException ex) { throw invalid(); }
    }
    static String hex(byte[] b) {
        char[] result = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            result[i*2] = Character.forDigit((b[i] & 255) >>> 4,16);
            result[i*2+1] = Character.forDigit(b[i] & 15,16);
        }
        return new String(result);
    }
    static byte[] sidRaw(String s) throws GeneralSecurityException {
        if (s == null || !s.matches("[0-9a-f]{32}")) throw invalid();
        byte[] raw = new byte[16];
        for (int i=0;i<16;i++) raw[i]=(byte)Integer.parseInt(s.substring(i*2,i*2+2),16);
        return raw;
    }
    static GeneralSecurityException invalid() {
        return new GeneralSecurityException("Invalid, expired or unconfirmed summary invitation");
    }
    static void validateClock(long expires, long now) throws GeneralSecurityException {
        if (now < 0 || expires < 0 || expires <= now || expires-now > TTL_SECONDS) throw invalid();
    }
    static void validateOrigin(String origin) throws GeneralSecurityException {
        try {
            if (origin == null || !origin.matches("https://[a-z0-9.:-]{1,253}")) throw invalid();
            URI u = URI.create(origin);
            String h=u.getHost();
            if (h == null || h.isEmpty() || h.endsWith(".") || h.length()>253 || u.getRawUserInfo()!=null
                    || !u.getRawPath().isEmpty() || u.getRawQuery()!=null || u.getRawFragment()!=null) throw invalid();
            for(String part:h.split("\\.",-1))
                if(!part.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"))throw invalid();
            int p=u.getPort();
            if(p==0 || p==443 || p>65535 || !origin.equals("https://"+h+(p<0?"":":"+p)))throw invalid();
        } catch (IllegalArgumentException ex) { throw invalid(); }
    }
    static ECPublicKey pub(String encoded) throws GeneralSecurityException {
        byte[] der=unwire(encoded,80,112);
        PublicKey decoded=KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
        if (!(decoded instanceof ECPublicKey) || !MessageDigest.isEqual(der,decoded.getEncoded())) throw invalid();
        ECPublicKey ec=(ECPublicKey)decoded;
        AlgorithmParameters std=AlgorithmParameters.getInstance("EC");
        std.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec expect=std.getParameterSpec(ECParameterSpec.class),got=ec.getParams();
        if (!got.getCurve().equals(expect.getCurve()) || !got.getGenerator().equals(expect.getGenerator()) ||
            !got.getOrder().equals(expect.getOrder()) || got.getCofactor()!=expect.getCofactor()) throw invalid();
        return ec;
    }
    static byte[] sha(byte[] b) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(b);
    }
    private static byte[] mac(byte[] k, byte[] m) throws GeneralSecurityException {
        Mac mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(k,"HmacSHA256"));
        return mac.doFinal(m);
    }
    private static byte[] concat(byte[] a, byte[] b) {
        return ByteBuffer.allocate(a.length+b.length).put(a).put(b).array();
    }
    // RFC 5869 Extract + single Expand block (SHA-256 output length).
    private static byte[] derive(byte[] secret, byte[] salt, String info) throws GeneralSecurityException {
        byte[] prk=mac(salt,secret);
        try { return mac(prk,concat(ascii(DOMAIN+"/"+info),new byte[]{1})); }
        finally { Arrays.fill(prk,(byte)0); }
    }
    private static byte[] stageMac(byte[] root, String stage, byte[] binding) throws GeneralSecurityException {
        if (root.length!=32 || binding.length!=32) throw invalid();
        return mac(root,concat(ascii(DOMAIN+"/"+stage+"\0"),binding));
    }
    public static byte[] revocation(byte[] root, boolean phone, byte[] binding) throws GeneralSecurityException {
        return stageMac(root,phone?"phone-revoke":"pc-revoke",binding);
    }
    private static String code(byte[] root, byte[] binding) throws GeneralSecurityException {
        long prefix = ByteBuffer.wrap(stageMac(root,"compare",binding)).getInt() & 0xFFFFFFFFL;
        return String.format(Locale.ROOT,"%06d",prefix % 1_000_000L);
    }
    public interface Signer {
        /** Input is the unprefixed transcript; implementation signs phone NUL + tx. */
        byte[] sign(byte[] transcript) throws GeneralSecurityException;
    }
    public static final class Invite implements AutoCloseable {
        public final long expires;
        public final String relay, pc, sid, fingerprint;
        private final byte[] secret, hash, id;
        private final ECPublicKey pcKey, pcEph;
        private boolean closed;
        private Invite(Matcher m, byte[] raw, long now) throws GeneralSecurityException {
            expires=Long.parseLong(m.group(1)); validateClock(expires,now);
            pc=m.group(2); pcEph=pub(m.group(3)); pcKey=pub(m.group(4));
            if (MessageDigest.isEqual(pcEph.getEncoded(),pcKey.getEncoded())) throw invalid();
            relay=m.group(5); validateOrigin(relay);
            sid=m.group(7); id=sidRaw(sid);
            fingerprint=hex(sha(pcKey.getEncoded())).substring(0,12);
            hash=sha(raw); secret=unwire(m.group(6),32,32);
        }
        public void valid(long now) throws GeneralSecurityException {
            if (closed) throw invalid();
            validateClock(expires,now);
        }
        String token(boolean phone) throws GeneralSecurityException {
            if(closed)throw invalid();
            byte[] raw=derive(secret,id,phone?"auth/phone":"auth/pc");
            try { return wire(raw); } finally { Arrays.fill(raw,(byte)0); }
        }
        private byte[] transform(String stage, byte[] body, boolean encrypt) throws GeneralSecurityException {
            if (closed || !STAGES.contains(stage) || body.length>2048 || (!encrypt && body.length<28)) throw invalid();
            byte[] key=derive(secret,id,"box/"+stage);
            byte[] iv=encrypt?new byte[12]:Arrays.copyOfRange(body,0,12);
            if(encrypt)RANDOM.nextBytes(iv);
            try {
                Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
                c.init(encrypt?Cipher.ENCRYPT_MODE:Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));
                c.updateAAD(ascii(DOMAIN+"/"+stage+"/"+sid));
                return encrypt?concat(iv,c.doFinal(body)):c.doFinal(body,12,body.length-12);
            } finally { Arrays.fill(key,(byte)0); }
        }
        byte[] seal(String stage,byte[] body) throws GeneralSecurityException { return transform(stage,body,true); }
        byte[] unseal(String stage,byte[] body) throws GeneralSecurityException { return transform(stage,body,false); }
        @Override public void close() { closed=true;Arrays.fill(secret,(byte)0); }
    }
    public static Invite fromLink(String link,long now) throws GeneralSecurityException {
        if(link == null || !link.startsWith(LINK) || link.length()>1800)throw invalid();
        byte[] raw=unwire(link.substring(LINK.length()),220,1100);
        try {
            Matcher parsed=INVITE.matcher(new String(raw,StandardCharsets.US_ASCII));
            if(!parsed.matches())throw invalid();
            return new Invite(parsed,raw,now);
        } finally { Arrays.fill(raw,(byte)0); }
    }
    public static final class Phone implements AutoCloseable {
        private final Invite invite;
        private final KeyPair own;
        private final ECPublicKey[] roles;
        private final byte[] challenge, phoneSig, binding, join;
        private byte[] root, approval;
        private int attempts;
        private boolean settled, closed;
        public Phone(Invite invite, String phone, String phoneSigningKey, Signer signer, long now) throws GeneralSecurityException {
            invite.valid(now);
            if (phone==null || !phone.matches(LABEL)) throw invalid();
            this.invite=invite;
            KeyPairGenerator gen=KeyPairGenerator.getInstance("EC");
            gen.initialize(new ECGenParameterSpec("secp256r1"));
            this.own=gen.generateKeyPair();
            this.roles=new ECPublicKey[]{pub(phoneSigningKey),invite.pcKey,(ECPublicKey)own.getPublic(),invite.pcEph};
            this.challenge=sha(concat(concat(ascii(DOMAIN+"/context\0"),invite.hash),ascii(phone)));
            byte[] tx=tx(now);
            this.binding=sha(tx);
            this.phoneSig=signer.sign(tx.clone());
            if (phoneSig==null || phoneSig.length<8 || phoneSig.length>96) throw invalid();
            // The local key is also verified; a changed OS identity can't authorize a pair.
            java.security.Signature verify=java.security.Signature.getInstance("SHA256withECDSA");
            verify.initVerify(roles[0]);verify.update(TelepathicEnrollment.signatureInput(true,tx));
            if(!verify.verify(phoneSig))throw invalid();
            byte[] fields=ascii(phone+"\n"+wire(roles[0].getEncoded())+"\n"+wire(roles[2].getEncoded())+"\n"+wire(phoneSig));
            this.join=invite.seal("join",fields);
        }
        private byte[] tx(long now) throws GeneralSecurityException {
            invite.valid(now);
            // The invitation above enforces its separate five minute TTL. Existing USB
            // enrollment gets identical transcript encoding and keeps its 120s gate.
            return TelepathicEnrollment.transcript(roles,EPOCH,invite.expires,challenge,invite.id,
                Math.max(now,invite.expires-120));
        }
        private void usable(long now) throws GeneralSecurityException {
            if(closed || settled)throw invalid();
            invite.valid(now);
        }
        public synchronized byte[] join(long now) throws GeneralSecurityException {
            usable(now);return join.clone();
        }
        public synchronized boolean ready() { return !closed && !settled && root!=null; }
        public synchronized boolean approved() { return !closed && !settled && approval!=null; }
        public synchronized String checkProof(byte[] proof,long now) throws GeneralSecurityException {
            usable(now);
            if(root!=null)throw invalid();
            byte[] pcSig=invite.unseal("pc-proof",proof);
            if(pcSig.length<8 || pcSig.length>96)throw invalid();
            root=TelepathicEnrollment.completePhone(roles,own,EPOCH,invite.expires,challenge,invite.id,
                Math.max(now,invite.expires-120),phoneSig,pcSig,(bound,expiry)->
                    expiry==invite.expires && MessageDigest.isEqual(binding,bound));
            return code(root,binding);
        }
        public synchronized byte[] approve(String seenOnPc,long now) throws GeneralSecurityException {
            usable(now);
            if(root==null || attempts>=3) throw invalid();
            if(seenOnPc==null || !seenOnPc.matches("[0-9]{6}")
                || !MessageDigest.isEqual(ascii(code(root,binding)),ascii(seenOnPc))){
                attempts++;throw invalid();
            }
            if(approval==null)approval=invite.seal("phone-ok",stageMac(root,"phone-ok",binding));
            return approval.clone();
        }
        public synchronized boolean lockedOut() { return attempts>=3; }
        /** One revocation frame in case both approvals reached the relay before local cancel. */
        synchronized byte[] pendingRevocation() throws GeneralSecurityException {
            return !closed && approval!=null && root!=null ? revocation(root,true,binding) : null;
        }
        public synchronized Established finish(byte[] pcApproval,long now) throws GeneralSecurityException {
            usable(now);
            if(root==null || approval==null ||
               !MessageDigest.isEqual(invite.unseal("pc-ok",pcApproval),stageMac(root,"pc-ok",binding))) throw invalid();
            settled=true;
            Established result=new Established(invite.sid,invite.pc,invite.relay,invite.token(true),binding.clone(),root.clone());
            close();
            return result;
        }
        @Override public synchronized void close() {
            closed=true; if(root!=null){Arrays.fill(root,(byte)0);root=null;} invite.close();
        }
    }
    public static final class Established implements AutoCloseable {
        public final String sid, pc, relay, token;
        public final byte[] binding, root;
        private Established(String sid,String pc,String relay,String token,byte[] binding,byte[] root){
            this.sid=sid;this.pc=pc;this.relay=relay;this.token=token;this.binding=binding;this.root=root;
        }
        @Override public void close(){Arrays.fill(root,(byte)0);}
    }
}

