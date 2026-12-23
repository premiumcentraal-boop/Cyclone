package com.cyclone.link;

import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import org.json.JSONObject;

/** What may come in over Wi-Fi. Narrower than USB: pairing needs the cable, and everything that isn't a read is numbered. */
public final class LinkGate {
    private final Predicate<String> handshake;
    private final Predicate<String> cableOnly;
    private final Predicate<String> read;

    /**
     * @param handshake operations that carry their own proof and change nothing by themselves
     * @param cableOnly operations that must not come in over Wi-Fi, pairing first of all
     * @param read operations that may be asked again freely; anything unknown is not one
     */
    public LinkGate(Predicate<String> handshake, Predicate<String> cableOnly, Predicate<String> read) {
        this.handshake = handshake;
        this.cableOnly = cableOnly;
        this.read = read;
    }

    /** Null: let it through. Otherwise the refusal. {@code trustOf} names the PC a session belongs to. */
    public String refusal(String line, String trustId, UnaryOperator<String> trustOf) {
        JSONObject json = LinkJson.read(line);
        if (json == null) return LinkLedger.refuse("", "INVALID_JSON", "Request must be one JSON object.");
        String id = json.optString("id");
        String op = json.optString("op");
        if (handshake.test(op)) return null;
        if (cableOnly.test(op)) return LinkLedger.refuse(id, "LINK_USB_ONLY", "Pairing needs the USB cable.");
        if (!trustId.equals(trustOf.apply(json.optString("auth")))) {
            return LinkLedger.refuse(id, "AUTH_REJECTED", "Trusted session is invalid, expired or revoked");
        }
        if (!op.equals(LinkBlobs.OP) && !read.test(op) && json.optJSONObject("link") == null) {
            return LinkLedger.refuse(id, "LINK_INVALID", "This request is not numbered.");
        }
        return null;
    }
}
