package com.cyclone.link.android;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import com.cyclone.link.LinkAnswer;
import com.cyclone.link.LinkLedger;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;

/**
 * The cable's end of the link: a socket with a name, which the PC reaches with {@code adb forward tcp:0 localabstract:NAME}.
 * Only adb itself may connect; another app on the phone is turned away. For an app without a socket of its own.
 */
public final class LinkUsb {
    private static final int ROOT = 0;
    private static final int SHELL = 2000;
    private static final int MAX_LINE = 1024 * 1024;
    private static final int MAX_CLIENTS = 6;

    private final String name;
    private final Function<String, LinkAnswer> onLine;
    private final Set<LocalSocket> clients = Collections.synchronizedSet(new HashSet<>());
    private volatile LocalServerSocket server;

    public LinkUsb(String name, Function<String, LinkAnswer> onLine) {
        this.name = name;
        this.onLine = onLine;
    }

    public synchronized void start() throws IOException {
        if (server != null) return;
        LocalServerSocket mine = new LocalServerSocket(name);
        server = mine;
        run("link-usb-accept", () -> {
            while (server == mine) {
                try {
                    LocalSocket client = mine.accept();
                    if (server != mine || clients.size() >= MAX_CLIENTS || !fromAdb(client)) {
                        close(client);
                        continue;
                    }
                    clients.add(client);
                    run("link-usb", () -> serve(client));
                } catch (IOException e) {
                    if (server != mine) return;
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException stop) {
                        return;
                    }
                }
            }
        });
    }

    public synchronized void stop() {
        LocalServerSocket mine = server;
        server = null;
        if (mine == null) return;
        ArrayList<LocalSocket> all;
        synchronized (clients) {
            all = new ArrayList<>(clients);
        }
        all.forEach(LinkUsb::close);
        // Closing doesn't end a waiting accept() on every Android; a last knock does.
        try (LocalSocket knock = new LocalSocket()) {
            knock.connect(new android.net.LocalSocketAddress(name));
        } catch (IOException e) {
            // Nobody waits any more.
        }
        try {
            mine.close();
        } catch (IOException e) {
            // Gone already.
        }
    }

    private static boolean fromAdb(LocalSocket client) {
        try {
            int uid = client.getPeerCredentials().getUid();
            return uid == SHELL || uid == ROOT;
        } catch (IOException e) {
            return false;
        }
    }

    private void serve(LocalSocket client) {
        try {
            InputStream input = new BufferedInputStream(client.getInputStream());
            OutputStream output = new BufferedOutputStream(client.getOutputStream());
            for (String line; (line = readLine(input)) != null; ) {
                LinkAnswer answer;
                try {
                    answer = onLine.apply(line);
                } catch (RuntimeException e) {
                    answer = new LinkAnswer(LinkLedger.refuse("", "INTERNAL_ERROR", "The request failed."));
                }
                output.write((answer.line + "\n").getBytes(StandardCharsets.UTF_8));
                if (answer.raw != null) output.write(answer.raw);
                output.flush();
            }
        } catch (IOException e) {
            // The cable came out; that is normal.
        } finally {
            clients.remove(client);
            close(client);
        }
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int next; (next = input.read()) >= 0; ) {
            if (next == '\n') return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            if (bytes.size() >= MAX_LINE) throw new IOException("line too long");
            bytes.write(next);
        }
        return null;
    }

    private static void run(String name, Runnable work) {
        Thread thread = new Thread(work, name);
        thread.setDaemon(true);
        thread.start();
    }

    private static void close(LocalSocket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // Gone already.
        }
    }
}
