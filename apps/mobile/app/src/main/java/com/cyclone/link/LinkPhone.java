package com.cyclone.link;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * One app's end of the link: a request line comes in over USB or Wi-Fi, one answer goes back, and it is the same request
 * whichever road it took. The app only says who may ask and what a line does ({@link App}).
 */
public final class LinkPhone {
    public static final String PING = "link.ping";

    public interface App {
        /** The name the owner knows. */
        String name();

        /** The PC a session belongs to, or null if the session is not good. */
        String ownerOf(String auth);

        /** Whether the owner has the PC connection switched on. */
        boolean on();

        /** Does what one request line asks and returns the answer line. Called on a worker thread. */
        String run(String line);

        /** Operations whose answer may name a file ({@code result.filePath}) the PC can fetch whole. */
        default Set<String> fileOps() {
            return Collections.emptySet();
        }

        /** The only folders such a file may come from. */
        default List<File> filesIn() {
            return Collections.emptyList();
        }

        /** The most bytes of answers and files to hold in memory for a PC to fetch. */
        default int memory() {
            return LinkBlobs.MAX_MEMORY;
        }

        /** Addresses on the local network, while the Wi-Fi road is on. */
        default List<String> addresses() {
            return Collections.emptyList();
        }

        /** Whether Android lets this app use the network with the screen off. */
        default boolean unrestricted() {
            return false;
        }
    }

    private final App app;
    private final LinkGate gate;
    private final LongSupplier clock;
    private final String boot = LinkCrypto.nonce();
    private final LinkBlobs blobs;
    private final LinkLedger ledger;
    private volatile LinkServer server;

    /** {@code clock}: milliseconds that keep counting while the phone sleeps (SystemClock.elapsedRealtime). */
    public LinkPhone(App app, LinkGate gate, LongSupplier clock) {
        this.app = app;
        this.gate = gate;
        this.clock = clock;
        blobs = new LinkBlobs(clock, LinkCrypto::nonce, app.memory());
        ledger = new LinkLedger(app.name(), boot, clock, auth -> app.ownerOf(auth) != null, app::run);
    }

    /** The server that is running now, or null. It is the app's to start and stop. */
    public void serving(LinkServer server) {
        this.server = server;
    }

    public LinkAnswer usb(String line) {
        String pong = ping(line);
        return pong != null ? new LinkAnswer(pong) : handle(line);
    }

    public LinkAnswer wifi(String trustId, String line) {
        String said = ping(line);
        if (said == null) said = gate.refusal(line, trustId, app::ownerOf);
        return said != null ? new LinkAnswer(said) : handle(line);
    }

    private LinkAnswer handle(String line) {
        LinkAnswer piece = piece(line);
        return piece != null ? piece : blobs.shape(line, ledger.handle(line), app.fileOps(), app.filesIn(), app::ownerOf);
    }

    private LinkAnswer piece(String line) {
        JSONObject json = asks(line, LinkBlobs.OP);
        if (json == null) return null;
        String owner = app.on() ? app.ownerOf(json.optString("auth")) : null;
        if (owner == null) return new LinkAnswer(LinkLedger.refuse(json.optString("id"), "AUTH_REJECTED", "Trusted session is invalid, expired or revoked"));
        JSONObject args = json.optJSONObject("args");
        return blobs.piece(json.optString("id"), owner, args == null ? new JSONObject() : args);
    }

    /** The heartbeat. It needs no session, so the link can stay up while the phone is locked. It says nothing private. */
    private String ping(String line) {
        JSONObject json = asks(line, PING);
        if (json == null) return null;
        JSONObject status = status();
        LinkJson.put(status, "clock", clock.getAsLong());
        return LinkJson.of("id", json.optString("id"), "ok", true, "error", JSONObject.NULL, "result", status).toString();
    }

    private static JSONObject asks(String line, String op) {
        JSONObject json = line.contains(op) ? LinkJson.read(line) : null;
        return json != null && op.equals(json.optString("op")) ? json : null;
    }

    public JSONObject status() {
        LinkServer now = server;
        boolean live = now != null && now.isRunning();
        return LinkJson.of("v", 1, "boot", boot, "wifi", live, "port", live ? (Object) now.port() : JSONObject.NULL,
            "lanes", new JSONArray(Collections.singletonList(LinkServer.DATA)), "unrestricted", app.unrestricted(),
            "addresses", new JSONArray(live ? app.addresses() : Collections.emptyList()));
    }

    /**
     * Holds bytes in memory for one PC to fetch, and gives what to put in the answer as {@code blob}; null if it is too large.
     * For a file that must not be written to storage. {@link #dropFiles} ends it.
     */
    public JSONObject offer(String trustId, byte[] bytes) {
        return blobs.keep(trustId, bytes);
    }

    /** Nothing that was offered can be fetched any more, not even the rest of a file that is on its way. */
    public void dropFiles() {
        blobs.clear();
    }

    /** The owner removed a PC. */
    public void forget(String trustId) {
        LinkServer now = server;
        if (now != null) now.drop(trustId);
        blobs.forget(trustId);
    }
}
