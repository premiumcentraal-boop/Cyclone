package com.cyclone.link;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import org.json.JSONObject;

/**
 * The Wi-Fi road of the PC link. Each side proves with its own key who it is, and they agree fresh AES-256-GCM keys. After
 * that, each record is one request line (PC to phone) or one answer line (phone to PC), which may be followed by a newline
 * and raw bytes; the request {@code id} matches them up.
 *
 * <p>A PC has two lanes: commands, and data for pictures and records, so a large answer never stands in front of a tap. The
 * lane is part of the version name both sides sign, and each lane has its own keys and its own hands here.
 *
 * <p>A PC that isn't trusted, or was removed, gets nothing. One connection per PC and lane: a new one replaces the old.
 */
public final class LinkServer {
    public static final String COMMANDS = "";
    public static final String DATA = "data";
    public static final int MAX_REQUEST_BYTES = 1024 * 1024 + 64;
    public static final int MAX_LINE_BYTES = 4096;
    private static final int MAX_GREETING = 4;

    /** A PC the phone trusts right now, or null (unknown or removed). */
    public interface Trust {
        String activePcPublicKey(String trustId);
    }

    /** This phone's own key. */
    public interface Signer {
        String phoneId();

        String sign(String transcript);
    }

    /** What an app fills in. The first four are needed. */
    public static final class Config {
        /** The app's own name in what both sides sign, so that one app's proof is never good for another. Same on the PC. */
        public String version;
        public Trust trust;
        public Signer identity;
        /** (trustId, request line) to the answer. */
        public BiFunction<String, String, LinkAnswer> onLine;
        /** The name the owner knows, for the sentences in a refusal. */
        public String app = "The app";
        public Runnable onChange = () -> {};
        /** Held for each message, so an answer leaves before the phone sleeps again. */
        public Consumer<Runnable> awake = Runnable::run;
        /** (lane, threads), on each worker thread, for an app that watches its own load. */
        public BiConsumer<String, Integer> working = (lane, threads) -> {};
        public InetAddress bindAddress;
        public int preferredPort;
        public long handshakeMs = 5_000;
        public int silentMs = 60_000;
    }

    private static final class Peer {
        final String trustId;
        final Socket socket;

        Peer(String trustId, Socket socket) {
            this.trustId = trustId;
            this.socket = socket;
        }
    }

    private final Config config;
    private volatile ServerSocket server;
    private volatile boolean running;
    private final AtomicInteger greeting = new AtomicInteger();
    private final Set<Socket> sockets = Collections.synchronizedSet(new HashSet<>());
    private final ConcurrentHashMap<String, Peer> peers = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor workers;
    private final ThreadPoolExecutor dataWorkers;

    public LinkServer(Config config) {
        if (config.version == null || config.trust == null || config.identity == null || config.onLine == null) {
            throw new IllegalArgumentException("version, trust, identity and onLine are needed");
        }
        this.config = config;
        workers = pool("wifi", 4);
        dataWorkers = pool("wifi-data", 2);
    }

    private ThreadPoolExecutor pool(String lane, int threads) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16), work -> daemon("link-work", () -> {
            config.working.accept(lane, threads);
            work.run();
        }), new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static Thread daemon(String name, Runnable work) {
        Thread thread = new Thread(work, name);
        thread.setDaemon(true);
        return thread;
    }

    public int port() {
        ServerSocket now = server;
        return now == null ? 0 : now.getLocalPort();
    }

    public boolean isRunning() {
        return running;
    }

    public Set<String> connectedPcs() {
        Set<String> ids = new HashSet<>();
        for (Peer peer : peers.values()) ids.add(peer.trustId);
        return ids;
    }

    public synchronized int start() throws IOException {
        if (running) return port();
        ServerSocket listener = new ServerSocket();
        try {
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(config.bindAddress, config.preferredPort), 4);
        } catch (IOException taken) {
            close(listener);
            listener = new ServerSocket(0, 4, config.bindAddress);
        }
        server = listener;
        running = true;
        ServerSocket mine = listener;
        daemon("link-accept", () -> acceptLoop(mine)).start();
        return listener.getLocalPort();
    }

    public synchronized void stop() {
        running = false;
        close(server);
        server = null;
        dropAll();
        workers.shutdown();
        dataWorkers.shutdown();
    }

    /** The owner removed this PC: its connection ends now, not at its next request. */
    public void drop(String trustId) {
        for (String lane : new String[] {COMMANDS, DATA}) {
            Peer peer = peers.remove(trustId + " " + lane);
            if (peer != null) close(peer.socket);
        }
    }

    /** The network went away: old connections can't come back, and holding them would hide that. */
    public void dropAll() {
        ArrayList<Socket> all;
        synchronized (sockets) {
            all = new ArrayList<>(sockets);
        }
        all.forEach(LinkServer::close);
    }

    private void acceptLoop(ServerSocket listener) {
        while (running) {
            Socket socket;
            try {
                socket = listener.accept();
            } catch (IOException e) {
                if (running && !listener.isClosed()) continue;
                break;
            }
            // Only the local network. A phone's mobile-data address is reachable by strangers.
            InetAddress from = socket.getInetAddress();
            if (!(from.isSiteLocalAddress() || from.isLinkLocalAddress() || from.isLoopbackAddress()) || greeting.get() >= MAX_GREETING) {
                close(socket);
                continue;
            }
            greeting.incrementAndGet();
            sockets.add(socket);
            daemon("link-pc", () -> {
                AtomicBoolean greeted = new AtomicBoolean();
                Runnable done = () -> {
                    if (greeted.compareAndSet(false, true)) greeting.decrementAndGet();
                };
                try {
                    serve(socket, done);
                } catch (Exception e) {
                    // A failed handshake or a PC that went away: close quietly, never crash the phone.
                } finally {
                    done.run();
                    sockets.remove(socket);
                    close(socket);
                }
            }).start();
        }
    }

    private void serve(Socket socket, Runnable greeted) throws Exception {
        socket.setTcpNoDelay(true);
        BufferedInputStream input = new BufferedInputStream(socket.getInputStream());
        DataOutputStream output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        long until = System.nanoTime() + config.handshakeMs * 1_000_000;
        KeyPair ephemeral = LinkCrypto.newEphemeral();
        String phoneNonce = LinkCrypto.nonce();
        String phoneEph = LinkCrypto.publicKeyB64(ephemeral.getPublic());
        String phoneId = config.identity.phoneId();
        writeLine(output, LinkJson.of("v", config.version, "phoneId", phoneId, "phoneNonce", phoneNonce, "phoneEph", phoneEph));

        JSONObject hello = new JSONObject(readLine(socket, input, until));
        String trustId = hello.optString("trustId");
        String pcNonce = hello.optString("pcNonce");
        String pcEph = hello.optString("pcEph");
        String pcSig = hello.optString("pcSig");
        String lane = hello.optString("lane");
        if (!lane.equals(COMMANDS) && !lane.equals(DATA)) {
            refuse(output, "BAD_HELLO");
            return;
        }
        // Wi-Fi has its own queues: answers to commands go in a faster one than pictures, records and video.
        if (lane.equals(COMMANDS)) {
            try {
                socket.setTrafficClass(0xB8);
            } catch (SocketException e) {
                // Then without.
            }
        }
        String version = lane.equals(COMMANDS) ? config.version : config.version + "/" + lane;
        if (trustId.trim().isEmpty() || pcNonce.length() < 16 || pcNonce.length() > 64 || pcEph.trim().isEmpty() || pcSig.trim().isEmpty()) {
            refuse(output, "BAD_HELLO");
            return;
        }
        String pcKey = config.trust.activePcPublicKey(trustId);
        if (pcKey == null) {
            refuse(output, "NOT_TRUSTED");
            return;
        }
        String transcript = LinkCrypto.transcript(version, phoneId, trustId, phoneNonce, pcNonce, phoneEph, pcEph);
        if (!LinkCrypto.verify(pcKey, transcript, pcSig)) {
            refuse(output, "BAD_SIGNATURE");
            return;
        }
        writeLine(output, LinkJson.of("ok", true, "phoneSig", config.identity.sign(transcript)));

        byte[] shared = LinkCrypto.ecdh(ephemeral.getPrivate(), LinkCrypto.decodePublicKey(pcEph));
        LinkCrypto.Keys keys = LinkCrypto.deriveKeys(shared, transcript, version);
        LinkCrypto.Sealer sealer = new LinkCrypto.Sealer(keys.phoneToPc, version);
        LinkCrypto.Opener opener = new LinkCrypto.Opener(keys.pcToPhone, version);
        Peer peer = new Peer(trustId, socket);
        String key = trustId + " " + lane;
        ThreadPoolExecutor hands = lane.equals(DATA) ? dataWorkers : workers;
        // The first record proves the PC holds the fresh key. Until then it can't push out a working connection.
        DataInputStream records = new DataInputStream(input);
        String line = readRecord(records, opener);
        greeted.run();
        Peer before = peers.put(key, peer);
        if (before != null) close(before.socket);
        config.onChange.run();
        try {
            socket.setSoTimeout(config.silentMs);  // the PC sends a heartbeat every 25 seconds or sooner
            while (running) {
                if (!pcKey.equals(config.trust.activePcPublicKey(trustId))) return;
                String request = line;
                try {
                    hands.execute(() -> config.awake.accept(() -> {
                        LinkAnswer answer = config.onLine.apply(trustId, request);
                        // Checked again: the owner may have removed this PC while the request ran.
                        if (!pcKey.equals(config.trust.activePcPublicKey(trustId))) {
                            close(socket);
                            return;
                        }
                        try {
                            writeRecord(output, sealer, answer);
                        } catch (IOException | RuntimeException e) {
                            close(socket);
                        }
                    }));
                } catch (RejectedExecutionException full) {
                    JSONObject ask = LinkJson.read(request);
                    writeRecord(output, sealer, new LinkAnswer(LinkLedger.refuse(ask == null ? "" : ask.optString("id"), LinkLedger.BUSY,
                        config.app + " on the phone is still busy. Try again in a moment.")));
                }
                line = readRecord(records, opener);
            }
        } finally {
            peers.remove(key, peer);
            config.onChange.run();
        }
    }

    private static String readRecord(DataInputStream input, LinkCrypto.Opener opener) throws IOException, GeneralSecurityException {
        int size = input.readInt();
        if (size < 29 || size > MAX_REQUEST_BYTES) throw new IOException("record size");
        byte[] sealed = new byte[size];
        input.readFully(sealed);
        return new String(opener.open(sealed), StandardCharsets.UTF_8);
    }

    /** Sealing and writing under one lock: the records must leave in the order they were counted. */
    private static void writeRecord(DataOutputStream output, LinkCrypto.Sealer sealer, LinkAnswer answer) throws IOException {
        byte[] plain = answer.line.getBytes(StandardCharsets.UTF_8);
        if (answer.raw != null) {
            byte[] both = new byte[plain.length + 1 + answer.raw.length];
            System.arraycopy(plain, 0, both, 0, plain.length);
            both[plain.length] = '\n';
            System.arraycopy(answer.raw, 0, both, plain.length + 1, answer.raw.length);
            plain = both;
        }
        synchronized (output) {
            byte[] sealed = sealer.seal(plain);
            output.writeInt(sealed.length);
            output.write(sealed);
            output.flush();
        }
    }

    private static void refuse(DataOutputStream output, String code) throws IOException {
        writeLine(output, LinkJson.of("ok", false, "code", code));
    }

    private static void writeLine(DataOutputStream output, JSONObject json) throws IOException {
        output.write((json + "\n").getBytes(StandardCharsets.UTF_8));
        output.flush();
    }

    /** One deadline for the whole line, so a stranger can't hold a place by sending a byte at a time. */
    private static String readLine(Socket socket, InputStream input, long until) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        while (true) {
            long left = (until - System.nanoTime()) / 1_000_000;
            if (left <= 0) throw new IOException("handshake took too long");
            socket.setSoTimeout((int) Math.max(1, left));
            int next = input.read();
            if (next < 0) throw new IOException("closed during handshake");
            if (next == '\n') return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            bytes.write(next);
            if (bytes.size() > MAX_LINE_BYTES) throw new IOException("handshake line too long");
        }
    }

    private static void close(java.io.Closeable what) {
        try {
            if (what != null) what.close();
        } catch (IOException e) {
            // Gone already.
        }
    }
}
