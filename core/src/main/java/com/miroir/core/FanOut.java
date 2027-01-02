package com.miroir.core;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sends one encoder's output to many viewers. Each viewer has its own bounded queue and is
 * written from its own HTTP thread, so a slow viewer can't hold up the encoder or the others.
 * A viewer that falls a queue behind skips ahead to the next keyframe.
 */
public final class FanOut {
    /** Every byte sent to viewers, for the diagnostics and the performance report. */
    public static final java.util.concurrent.atomic.AtomicLong BYTES_SENT = new java.util.concurrent.atomic.AtomicLong();


    public interface Listener {
        /** A viewer joined, left, or needs a keyframe to continue. */
        public void onChange(boolean needKeyframe);
    }

    private static final class Chunk {
        public final byte[] data;
        public final boolean key;
        public Chunk(byte[] data, boolean key) { this.data = data; this.key = key; }
    }

    private static final Chunk CLOSE = new Chunk(new byte[0], true);

    private static final class Client {
        public final ArrayBlockingQueue<Chunk> queue;
        public volatile boolean needKey;
        /** Chunks written to this viewer, and how many of them {@link #worstDelivered} has seen. */
        public volatile int sent;
        public int sentSeen;
        public boolean seen;
        /** Chunks it lost for falling behind, not yet told to its sink; and whether it still is. */
        public final AtomicInteger missed = new AtomicInteger();
        public volatile boolean behind;
        /** The header it began with, and whether it can take a new one mid-stream. */
        public final byte[] header;
        public final boolean follows;
        /** Hung up: survives an overflow clearing the queued CLOSE, so no later frames reach it. */
        public volatile boolean closing;
        public Client(int capacity, boolean needKey, byte[] header, boolean follows) {
            this.queue = new ArrayBlockingQueue<>(capacity);
            this.needKey = needKey;
            this.header = header;
            this.follows = follows;
        }
    }

    private final CopyOnWriteArrayList<Client> clients = new CopyOnWriteArrayList<>();
    private final int capacity;
    private final Listener listener;
    private final AtomicInteger published = new AtomicInteger();
    private int publishedSeen;
    // The header for viewers already in, set when the stream changes shape; null until then
    private volatile byte[] header;

    public FanOut(int capacity, Listener listener) {
        this.capacity = capacity;
        this.listener = listener;
    }

    public int size() { return clients.size(); }

    /** Queues a chunk for every viewer. Viewers waiting for a keyframe skip anything else. */
    public void publish(byte[] data, boolean key) {
        Chunk chunk = new Chunk(data, key);
        published.incrementAndGet();
        boolean wantKey = false;
        for (Client c : clients) {
            if (c.closing) continue;
            if (c.needKey) {
                if (!key) {
                    if (c.behind) c.missed.incrementAndGet();
                    continue;
                }
                c.needKey = false;
                c.behind = false;
            }
            if (!c.queue.offer(chunk)) {
                // Too far behind: drop the backlog and restart from the next keyframe
                c.missed.addAndGet(c.queue.size() + 1);
                c.queue.clear();
                c.needKey = true;
                c.behind = true;
                wantKey = true;
            }
        }
        if (wantKey && listener != null) listener.onChange(true);
    }

    /**
     * Since the last call: the smallest share of the published chunks that one viewer was sent,
     * 1 with no viewers, or -1 if nothing was published. A viewer that just joined counts from
     * the next call. Only ever called from one thread.
     */
    public synchronized float worstDelivered() {
        int p = published.get(), made = p - publishedSeen;
        publishedSeen = p;
        float worst = made > 0 ? 1 : -1;
        for (Client c : clients) {
            int s = c.sent, got = s - c.sentSeen;
            c.sentSeen = s;
            if (!c.seen) { c.seen = true; continue; }
            if (made > 0) worst = Math.min(worst, Math.min(1f, got / (float) made));
        }
        return worst;
    }

    /** After a gap (pause), every viewer has to restart from a keyframe. */
    public void restartFromKeyframe() {
        for (Client c : clients) {
            c.queue.clear();
            c.needKey = true;
        }
    }

    /** Ends every viewer's stream; their pages reconnect and get the new header. */
    public void closeAll() {
        header = null;
        for (Client c : clients) close(c);
    }

    /**
     * A new encoder takes over: viewers that can't take a new header mid-stream are hung up. The
     * others go on: the format sends the new keyframe first, and sound in the same stream keeps
     * flowing meanwhile.
     */
    public void replaced() {
        for (Client c : clients) {
            if (c.follows) continue;
            close(c);
        }
    }

    private static void close(Client c) {
        c.closing = true;
        c.queue.clear();
        c.queue.offer(CLOSE);
    }

    /**
     * The header (an init segment) for the stream from here on, in line with the chunks: each viewer
     * that began with another gets it next. Null to forget it.
     */
    public void newHeader(byte[] header) {
        this.header = header;
        if (header == null) return;
        for (Client c : clients) give(c, header);
    }

    /** Queues {@code header} for {@code c} unless it began with the same; one that fell behind starts again after it. */
    private void give(Client c, byte[] header) {
        if (c.closing) return;
        if (c.header != null && java.util.Arrays.equals(header, c.header)) return;
        Chunk h = new Chunk(header, false);
        if (c.queue.offer(h)) return;
        c.missed.addAndGet(c.queue.size());
        c.queue.clear();
        c.needKey = true;
        c.behind = true;
        c.queue.offer(h);
    }

    /** The header set by {@link #newHeader}, or null. */
    public byte[] header() { return header; }

    /** Where a viewer's chunks go, for viewers that aren't a plain stream of bytes (RTSP). */
    public interface Sink {
        void write(byte[] chunk) throws IOException;

        /** Chunks this viewer lost for falling behind, told before the next one it gets. */
        default void missed(int chunks) {}
    }

    /**
     * Writes {@code header} and then queued chunks to {@code os} until the viewer leaves or
     * {@link #closeAll} is called. Runs on the caller's thread.
     */
    /** Linux's TCP_NOTSENT_LOWAT, which Android's OsConstants doesn't name. */
    private static final int TCP_NOTSENT_LOWAT = 25;
    /** Unsent bytes the phone keeps for a viewer, on kernels where that limit works. */
    public static final int UNSENT_MAX = 16 * 1024;
    /** The send buffer asked for elsewhere: the kernel doubles it, and it carries about 10 Mbit/s at 100 ms. */
    public static final int SEND_BUFFER = 64 * 1024;
    /** Kernels from 6.1 wake a writer TCP_NOTSENT_LOWAT holds; older ones may not, and the stream stops. */
    static final boolean UNSENT_LIMIT_WORKS = kernelAtLeast(System.getProperty("os.version"), 6, 1);

    static boolean kernelAtLeast(String version, int major, int minor) {
        java.util.regex.Matcher m = version == null ? null : java.util.regex.Pattern.compile("^(\\d+)\\.(\\d+)").matcher(version);
        if (m == null || !m.find()) return false;
        int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2));
        return a > major || a == major && b >= minor;
    }

    /**
     * Keeps the phone from piling up seconds of old data for a slow viewer: the default send
     * buffer grows to megabytes. A viewer that falls behind then does so here, where it skips to
     * something new. Where the kernel can, only what isn't sent yet is limited, so a fast viewer
     * far away keeps its speed. Elsewhere, with {@code orSmallBuffer}, a small send buffer: fine
     * for pictures each whole on their own (MJPEG), but a video stream would skip to its next
     * keyframe, seconds away, as soon as a link's pace wobbles.
     */
    public static void holdLittle(Socket socket, boolean orSmallBuffer) {
        if (UNSENT_LIMIT_WORKS && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            try (android.os.ParcelFileDescriptor fd = android.os.ParcelFileDescriptor.fromSocket(socket)) {
                android.system.Os.setsockoptInt(fd.getFileDescriptor(), android.system.OsConstants.IPPROTO_TCP, TCP_NOTSENT_LOWAT, UNSENT_MAX);
                return;
            } catch (Exception | LinkageError e) {
                // A TLS socket without its own descriptor: the buffer below
            }
        }
        if (!orSmallBuffer) return;
        try {
            socket.setSendBufferSize(SEND_BUFFER);
        } catch (java.io.IOException e) {
            // As before
        }
    }

    public void serve(Socket socket, OutputStream os, byte[] header, boolean waitForKeyframe) {
        serve(socket, os, header, waitForKeyframe, true);
    }

    /** {@code follows}: whether the viewer can take a new header mid-stream (see {@link #replaced}). */
    public void serve(Socket socket, OutputStream os, byte[] header, boolean waitForKeyframe, boolean follows) {
        try {
            os.write(header);
            os.flush();
        } catch (IOException e) {
            try { socket.close(); } catch (IOException ignored) {}
            return;
        }
        serve(socket, chunk -> {
            os.write(chunk);
            os.flush();
        }, waitForKeyframe, header, follows);
    }

    /** Hands queued chunks to {@code sink} until the viewer leaves or {@link #closeAll} is called. */
    public void serve(Socket socket, Sink sink, boolean waitForKeyframe) {
        serve(socket, sink, waitForKeyframe, null, true);
    }

    private void serve(Socket socket, Sink sink, boolean waitForKeyframe, byte[] began, boolean follows) {
        if (socket != null) holdLittle(socket, false);
        Client c = new Client(capacity, waitForKeyframe, began, follows);
        try {
            clients.add(c);
            // Began with the header from before a change that came meanwhile
            byte[] h = header;
            if (h != null && began != null) give(c, h);
            if (listener != null) listener.onChange(waitForKeyframe);
            while (!socket.isClosed()) {
                Chunk chunk = c.queue.poll(1, TimeUnit.SECONDS);
                if (c.closing || chunk == CLOSE) break;
                if (chunk == null) continue;
                int lost = c.missed.getAndSet(0);
                if (lost > 0) sink.missed(lost);
                sink.write(chunk.data);
                BYTES_SENT.addAndGet(chunk.data.length);
                c.sent++;
            }
        } catch (IOException ignored) {
            // viewer went away
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (clients.remove(c) && listener != null) listener.onChange(false);
            try { socket.close(); } catch (IOException ignored) {}
        }
    }
}
