package com.cyclone.link;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.json.JSONObject;

/**
 * Pictures, files and large answers a PC fetches in pieces, so a drop costs one piece and nothing large ever stands in front
 * of a tap. Only the PC it was made for can read it, only while its session is good, and for {@link #KEEP_MS} after its last
 * piece.
 */
public final class LinkBlobs {
    public static final String OP = "link.blob";
    public static final long KEEP_MS = 120_000L;
    public static final int MAX_PIECE = 1024 * 1024;
    public static final int MAX_BLOBS = 16;
    public static final int MAX_MEMORY = 24 * 1024 * 1024;
    public static final int PART_FROM = 64 * 1024;

    private static final class Blob {
        final String owner;
        final byte[] bytes;
        final File file;
        final long size;
        long until;

        Blob(String owner, byte[] bytes, File file, long size) {
            this.owner = owner;
            this.bytes = bytes;
            this.file = file;
            this.size = size;
        }

        int held() {
            return bytes == null ? 0 : bytes.length;
        }
    }

    private final LongSupplier clock;
    private final Supplier<String> newId;
    private final int memory;
    private final LinkedHashMap<String, Blob> blobs = new LinkedHashMap<>();

    public LinkBlobs(LongSupplier clock, Supplier<String> newId) {
        this(clock, newId, MAX_MEMORY);
    }

    /** {@code memory}: the most bytes to hold at once. */
    public LinkBlobs(LongSupplier clock, Supplier<String> newId, int memory) {
        this.clock = clock;
        this.newId = newId;
        this.memory = memory;
    }

    /** What the PC needs to fetch it, or null if it is too large to hold in memory. */
    public JSONObject keep(String owner, byte[] bytes) {
        if (bytes.length == 0 || bytes.length > memory) return null;
        return add(new Blob(owner, bytes, null, bytes.length), LinkCrypto.sha256(bytes));
    }

    public JSONObject keep(String owner, File file) {
        long size = 0;
        MessageDigest digest;
        try (InputStream input = new FileInputStream(file)) {
            digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            for (int n; (n = input.read(buffer)) >= 0; size += n) digest.update(buffer, 0, n);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            return null;
        }
        return size == 0 ? null : add(new Blob(owner, null, file, size), digest.digest());
    }

    private synchronized JSONObject add(Blob blob, byte[] digest) {
        long now = clock.getAsLong();
        blobs.values().removeIf(it -> now > it.until);
        while (blobs.size() >= MAX_BLOBS || blobs.values().stream().mapToLong(Blob::held).sum() + blob.held() > memory) {
            blobs.remove(blobs.keySet().iterator().next());
        }
        String id = newId.get();
        blob.until = now + KEEP_MS;
        blobs.put(id, blob);
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest) hex.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return LinkJson.of("id", id, "size", blob.size, "sha256", hex.toString());
    }

    /** One piece for {@code owner}. */
    public LinkAnswer piece(String requestId, String owner, JSONObject args) {
        long offset = args.optLong("offset", -1);
        Blob blob;
        synchronized (this) {
            blob = blobs.get(args.optString("blob"));
            if (blob == null || !blob.owner.equals(owner) || clock.getAsLong() > blob.until) {
                return new LinkAnswer(LinkLedger.refuse(requestId, "LINK_GONE", "The phone no longer has this."));
            }
            blob.until = clock.getAsLong() + KEEP_MS;
        }
        if (offset < 0 || offset >= blob.size) return new LinkAnswer(LinkLedger.refuse(requestId, "LINK_INVALID", "Bad offset."));
        int most = Math.max(1, Math.min(args.optInt("max", MAX_PIECE), MAX_PIECE));
        int size = (int) Math.min(most, blob.size - offset);
        byte[] raw;
        if (blob.bytes != null) {
            raw = Arrays.copyOfRange(blob.bytes, (int) offset, (int) offset + size);
        } else {
            raw = new byte[size];
            try (RandomAccessFile file = new RandomAccessFile(blob.file, "r")) {
                file.seek(offset);
                file.readFully(raw);
            } catch (IOException | RuntimeException e) {
                return new LinkAnswer(LinkLedger.refuse(requestId, "LINK_GONE", "The phone no longer has this."));
            }
        }
        // "raw" comes last, where the USB side of the PC looks for how many bytes follow the line.
        String head = LinkJson.of("id", requestId, "ok", true).toString();
        return new LinkAnswer(head.substring(0, head.length() - 1) + ",\"raw\":" + size + "}", raw);
    }

    public synchronized void clear() {
        blobs.clear();
    }

    public synchronized void forget(String owner) {
        blobs.values().removeIf(it -> it.owner.equals(owner));
    }

    /**
     * After an operation ran. A PC that asked for {@code parts} gets a large answer as something to fetch; one that asked for
     * the {@code whole} picture (or file) of one of {@code fileOps} gets it the same way, instead of a path on the phone it
     * can't open. Only a file inside {@code filesIn} is ever offered.
     */
    public LinkAnswer shape(String line, String answer, Set<String> fileOps, List<File> filesIn, UnaryOperator<String> ownerOf) {
        boolean whole = line.contains("\"whole\":true");
        boolean large = line.contains("\"parts\":true") && answer.length() > PART_FROM;
        JSONObject ask = whole || large ? LinkJson.read(line) : null;
        String owner = ask == null ? null : ownerOf.apply(ask.optString("auth"));
        if (owner == null) return new LinkAnswer(answer);
        JSONObject args = ask.optJSONObject("args");
        if (whole && fileOps.contains(ask.optString("op")) && args != null && args.optBoolean("whole")) {
            JSONObject json = LinkJson.read(answer);
            JSONObject result = json == null ? null : json.optJSONObject("result");
            if (result == null) return new LinkAnswer(answer);
            String path = result.optString("filePath").trim();
            result.remove("filePath");
            if (!path.isEmpty() && inside(new File(path), filesIn)) {
                JSONObject kept = keep(owner, new File(path));
                if (kept != null) LinkJson.put(result, "blob", kept);
            }
            return new LinkAnswer(json.toString());
        }
        if (!large || !Boolean.TRUE.equals(ask.opt("parts"))) return new LinkAnswer(answer);
        JSONObject kept = keep(owner, answer.getBytes(StandardCharsets.UTF_8));
        return new LinkAnswer(kept == null ? answer : LinkJson.of("id", ask.optString("id"), "ok", true, "parts", kept).toString());
    }

    private static boolean inside(File file, List<File> folders) {
        try {
            for (File folder : folders) if (file.getCanonicalFile().toPath().startsWith(folder.getCanonicalFile().toPath())) return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
        return false;
    }
}
