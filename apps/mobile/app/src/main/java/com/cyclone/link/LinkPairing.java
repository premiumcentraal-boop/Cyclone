package com.cyclone.link;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Pairing for an app that has none of its own. Over the cable only: the PC and the phone show the same six digits, the owner
 * compares them and taps Allow on the phone, and each side proves it holds the key it named. The phone keeps the PC's public
 * key and a digest of the PC's session word, never the word itself.
 */
public final class LinkPairing implements LinkServer.Trust {
    public static final String BEGIN = "link.pair.begin";
    public static final String COMPLETE = "link.pair.complete";
    public static final long LASTS_MS = 90_000L;
    public static final int MAX_PCS = 4;

    /** Where the paired PCs are kept: this app's private storage. */
    public interface Store {
        /** What {@link #write} was last given, or null. */
        String read();

        void write(String json);
    }

    /** The question the phone's screen shows. */
    public static final class Question {
        public final String pcName;
        public final String digits;
        public final long until;
        private final String trustId;
        private final String pcKey;
        private final String transcript;
        private boolean allowed;

        private Question(String pcName, String digits, long until, String trustId, String pcKey, String transcript) {
            this.pcName = pcName;
            this.digits = digits;
            this.until = until;
            this.trustId = trustId;
            this.pcKey = pcKey;
            this.transcript = transcript;
        }
    }

    public static final class Pc {
        public final String trustId;
        public final String name;
        private final String key;
        private final String word;

        private Pc(JSONObject row) {
            trustId = row.optString("trustId");
            name = row.optString("name");
            key = row.optString("key");
            word = row.optString("word");
        }

        private JSONObject row() {
            return LinkJson.of("trustId", trustId, "name", name, "key", key, "word", word);
        }
    }

    private final String version;
    private final LinkServer.Signer identity;
    private final String phoneKey;
    private final Store store;
    private final LongSupplier clock;
    private Question question;
    private String denied;

    public LinkPairing(String version, LinkServer.Signer identity, String phoneKey, Store store, LongSupplier clock) {
        this.version = version;
        this.identity = identity;
        this.phoneKey = phoneKey;
        this.store = store;
        this.clock = clock;
    }

    public static boolean isOp(String op) {
        return BEGIN.equals(op) || COMPLETE.equals(op);
    }

    /** What both sides show. Mirrors {@code telepathic_link/pairing.py}. */
    static String digits(String transcript) {
        int number = ByteBuffer.wrap(LinkCrypto.sha256(("digits\n" + transcript).getBytes(StandardCharsets.UTF_8))).getInt() & 0x7fffffff;
        return String.format(java.util.Locale.ROOT, "%06d", number % 1_000_000);
    }

    /** The answer to one of the two pairing requests. Never call it for a line that came over Wi-Fi. */
    public synchronized String handle(String line) {
        JSONObject json = LinkJson.read(line);
        if (json == null) return LinkLedger.refuse("", "INVALID_JSON", "Request must be one JSON object.");
        String id = json.optString("id");
        JSONObject args = json.optJSONObject("args");
        if (args == null) args = new JSONObject();
        return BEGIN.equals(json.optString("op")) ? begin(id, args) : complete(id, args);
    }

    private String begin(String id, JSONObject args) {
        String name = args.optString("pcName").replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
        String pcKey = args.optString("pcKey");
        String pcNonce = args.optString("pcNonce");
        if (name.isEmpty() || name.length() > 60 || pcNonce.length() < 16 || pcNonce.length() > 64 || !isKey(pcKey)) {
            return LinkLedger.refuse(id, "LINK_INVALID", "This pairing request is not complete.");
        }
        if (question() != null) return LinkLedger.refuse(id, "PAIRING_BUSY", "The phone is still asking about another request.");
        if (pcs().size() >= MAX_PCS) return LinkLedger.refuse(id, "TOO_MANY_PCS", "Remove a paired PC on the phone first.");
        String trustId = LinkCrypto.nonce();
        String phoneNonce = LinkCrypto.nonce();
        String transcript = String.join("\n", version + "/pair", identity.phoneId(), phoneKey, trustId, pcKey, pcNonce, phoneNonce);
        question = new Question(name, digits(transcript), clock.getAsLong() + LASTS_MS, trustId, pcKey, transcript);
        return ok(id, LinkJson.of("phoneId", identity.phoneId(), "phoneKey", phoneKey, "trustId", trustId, "phoneNonce", phoneNonce, "expiresInMs", LASTS_MS));
    }

    private String complete(String id, JSONObject args) {
        String trustId = args.optString("trustId");
        if (!trustId.isEmpty() && trustId.equals(denied)) return LinkLedger.refuse(id, "TRUST_REJECTED", "Not allowed on the phone.");
        Question now = question();
        if (now == null || !now.trustId.equals(trustId)) return LinkLedger.refuse(id, "TRUST_EXPIRED", "This pairing request ended. Start again.");
        if (!LinkCrypto.verify(now.pcKey, now.transcript, args.optString("pcSig"))) {
            return LinkLedger.refuse(id, "AUTH_SIGNATURE_INVALID", "The PC did not prove its key.");
        }
        if (!now.allowed) return LinkLedger.refuse(id, "PHONE_CONFIRMATION_REQUIRED", "Compare the digits and allow this PC on the phone.");
        String word = LinkCrypto.nonce() + LinkCrypto.nonce();
        List<Pc> all = pcs();
        all.removeIf(pc -> pc.key.equals(now.pcKey));
        all.add(new Pc(LinkJson.of("trustId", now.trustId, "name", now.pcName, "key", now.pcKey, "word", digest(word))));
        save(all);
        question = null;
        return ok(id, LinkJson.of("auth", word, "phoneSig", identity.sign(now.transcript + "\n" + digest(word))));
    }

    /** What the phone should ask now, or null. */
    public synchronized Question question() {
        if (question != null && clock.getAsLong() >= question.until) question = null;
        return question;
    }

    /** The owner's tap. It counts only for the question that was on the screen. */
    public synchronized boolean decide(Question shown, boolean allow) {
        if (shown == null || question() != shown) return false;
        if (allow) {
            shown.allowed = true;
        } else {
            denied = shown.trustId;
            question = null;
        }
        return true;
    }

    public synchronized List<Pc> pcs() {
        List<Pc> all = new ArrayList<>();
        try {
            String kept = store.read();
            JSONArray rows = kept == null ? new JSONArray() : new JSONArray(kept);
            for (int i = 0; i < rows.length(); i++) all.add(new Pc(rows.getJSONObject(i)));
        } catch (org.json.JSONException e) {
            all.clear();  // Damaged: then no PC is trusted.
        }
        return all;
    }

    /** The owner removed a PC. Call {@link LinkPhone#forget} too, so that its connection ends now. */
    public synchronized void remove(String trustId) {
        List<Pc> all = pcs();
        if (all.removeIf(pc -> pc.trustId.equals(trustId))) save(all);
    }

    /** The PC a session word belongs to, or null. */
    public String ownerOf(String auth) {
        if (auth == null || auth.isEmpty()) return null;
        byte[] given = digest(auth).getBytes(StandardCharsets.US_ASCII);
        String owner = null;
        for (Pc pc : pcs()) if (MessageDigest.isEqual(given, pc.word.getBytes(StandardCharsets.US_ASCII))) owner = pc.trustId;
        return owner;
    }

    @Override
    public String activePcPublicKey(String trustId) {
        for (Pc pc : pcs()) if (pc.trustId.equals(trustId)) return pc.key;
        return null;
    }

    private void save(List<Pc> all) {
        JSONArray rows = new JSONArray();
        for (Pc pc : all) rows.put(pc.row());
        store.write(rows.toString());
    }

    private static String digest(String word) {
        return LinkCrypto.b64(LinkCrypto.sha256(word.getBytes(StandardCharsets.UTF_8)));
    }

    private static boolean isKey(String key) {
        try {
            return LinkCrypto.decodePublicKey(key) != null;
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    private static String ok(String id, JSONObject result) {
        return LinkJson.of("id", id, "ok", true, "error", JSONObject.NULL, "result", result).toString();
    }
}
