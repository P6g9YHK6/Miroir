package com.miroir.core;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.net.Socket;

/**
 * A viewer's connection that gives up on a write making no progress for {@link #DEADLINE_MS}:
 * a phone or laptop that vanished from the Wi-Fi leaves no error, and its write would block
 * for many minutes with its thread and buffers. {@link #sweep} runs every few seconds.
 */
public class DeadlineStream extends BufferedOutputStream {
    public static final long DEADLINE_MS = 10_000;
    private static final java.util.Set<DeadlineStream> open =
        java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    public final Socket socket;
    /** When the write going on began, 0 between writes. */
    private volatile long writingSince;

    public DeadlineStream(Socket socket, int size) throws IOException {
        super(socket.getOutputStream(), size);
        this.socket = socket;
        open.add(this);
    }

    private boolean begin() {
        if (writingSince != 0) return false;
        writingSince = android.os.SystemClock.uptimeMillis();
        return true;
    }

    @Override public synchronized void write(byte[] b, int off, int len) throws IOException {
        boolean mine = begin();
        try { super.write(b, off, len); } finally { if (mine) writingSince = 0; }
    }
    @Override public synchronized void write(int b) throws IOException {
        boolean mine = begin();
        try { super.write(b); } finally { if (mine) writingSince = 0; }
    }
    @Override public synchronized void flush() throws IOException {
        boolean mine = begin();
        try { super.flush(); } finally { if (mine) writingSince = 0; }
    }
    /**
     * Closing hangs up at once. Sending what's left first, as streams normally do, would wait for a
     * slow viewer, and crashes on the main thread, where Android allows no network use.
     */
    @Override public void close() throws IOException {
        open.remove(this);
        socket.close();
    }

    /** Hangs up the connections stuck in one write too long; returns how many. */
    public static int sweep(long now) {
        int stuck = 0;
        for (DeadlineStream d : open) {
            if (d.socket.isClosed()) { open.remove(d); continue; }
            long since = d.writingSince;
            if (since == 0 || now - since < DEADLINE_MS) continue;
            open.remove(d);
            stuck++;
            // Not here: closing a TLS connection says goodbye, which can block too
            Thread t = new Thread(() -> { try { d.socket.close(); } catch (IOException ignored) {} }, "HangUp");
            t.setDaemon(true);
            t.start();
        }
        return stuck;
    }
}
