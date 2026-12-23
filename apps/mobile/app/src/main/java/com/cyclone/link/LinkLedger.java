package com.cyclone.link;

import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import org.json.JSONObject;

/**
 * What keeps an action from running twice or late when the PC's connection drops. USB and Wi-Fi share one ledger, so a
 * request sent over one and repeated over the other is still one request.
 *
 * <p>The PC adds {@code link: {epoch, n, boot, by}} to a request line. {@code epoch} is random per start of the PC app,
 * {@code n} counts up, {@code boot} is this process's own mark and {@code by} is the latest moment to start, on this phone's
 * clock. The same line again gets the first answer back; it never runs again. A line without {@code link} (an older PC, over
 * USB) is handled as before.
 */
public final class LinkLedger {
    public static final int KEPT = 200;
    public static final long MAX_AHEAD_MS = 10_000L;
    public static final long WAIT_MS = 8_000L;
    public static final int MAX_KEPT_ANSWER = 64 * 1024;
    public static final String TOO_LATE = "LINK_TOO_LATE";
    public static final String RESTARTED = "LINK_RESTARTED";
    public static final String BUSY = "PHONE_APP_BUSY";

    private static final class Entry {
        final String digest;
        final long by;
        final CountDownLatch done = new CountDownLatch(1);
        volatile String answer;

        Entry(String digest, long by) {
            this.digest = digest;
            this.by = by;
        }
    }

    private final String app;
    private final String boot;
    private final LongSupplier clock;
    private final Predicate<String> authorized;
    private final UnaryOperator<String> run;
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();

    /** {@code app} is the name the owner knows, for the sentences in a refusal. */
    public LinkLedger(String app, String boot, LongSupplier clock, Predicate<String> authorized, UnaryOperator<String> run) {
        this.app = app;
        this.boot = boot;
        this.clock = clock;
        this.authorized = authorized;
        this.run = run;
    }

    /** The answer for one request line. A bad line goes on to the app, which words that refusal. */
    public String handle(String line) {
        JSONObject json = LinkJson.read(line);
        JSONObject link = json == null ? null : json.optJSONObject("link");
        if (link == null) return run.apply(line);
        String id = json.optString("id");
        String epoch = link.optString("epoch");
        long n = link.optLong("n", -1);
        long by = link.optLong("by", -1);
        if (epoch.length() < 16 || epoch.length() > 64 || n < 0 || by < 0) return refuse(id, "LINK_INVALID", "This request is not numbered correctly.");
        if (!link.optString("boot").equals(boot)) return refuse(id, RESTARTED, app + " on the phone restarted. Check the phone before repeating.");

        String key = epoch + ":" + n;
        String digest = LinkCrypto.b64(LinkCrypto.sha256(line.getBytes(StandardCharsets.UTF_8)));
        Entry entry;
        boolean first = false;
        synchronized (entries) {
            entry = entries.get(key);
            if (entry == null) {
                long now = clock.getAsLong();
                if (now > by) return refuse(id, TOO_LATE, "This request arrived too late and was not run.");
                if (by - now > MAX_AHEAD_MS) return refuse(id, "LINK_INVALID", "This request's time limit is too long.");
                if (!makeRoom(now)) return refuse(id, BUSY, app + " on the phone is still busy. Try again in a moment.");
                entry = new Entry(digest, by);
                entries.put(key, entry);
                first = true;
            }
        }
        if (first) {
            try {
                String answer = run.apply(line);
                if (answer.length() <= MAX_KEPT_ANSWER) entry.answer = answer;
                return answer;
            } finally {
                entry.done.countDown();
            }
        }
        if (!entry.digest.equals(digest)) return refuse(id, "LINK_INVALID", "This number was used for another request.");
        if (!authorized.test(json.optString("auth"))) return refuse(id, "AUTH_REJECTED", "Trusted session is invalid, expired or revoked");
        try {
            if (!entry.done.await(WAIT_MS, TimeUnit.MILLISECONDS)) return refuse(id, "LINK_STILL_RUNNING", "The phone is still working on this.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return refuse(id, "LINK_STILL_RUNNING", "The phone is still working on this.");
        }
        String answer = entry.answer;
        return answer != null ? answer : refuse(id, "LINK_ANSWER_GONE", "This was done, but its answer is no longer kept.");
    }

    /** Forgets the oldest finished request whose own time limit has passed: a repeat of it is refused as too late anyway. */
    private boolean makeRoom(long now) {
        if (entries.size() < KEPT) return true;
        for (Iterator<Entry> each = entries.values().iterator(); each.hasNext(); ) {
            Entry entry = each.next();
            if (entry.done.getCount() == 0L && now > entry.by) {
                each.remove();
                break;
            }
        }
        return entries.size() < KEPT * 5;
    }

    public static String refuse(String id, String code, String message) {
        return LinkJson.of("id", id, "ok", false, "result", JSONObject.NULL,
            "error", LinkJson.of("code", code, "message", message, "details", JSONObject.NULL)).toString();
    }
}
