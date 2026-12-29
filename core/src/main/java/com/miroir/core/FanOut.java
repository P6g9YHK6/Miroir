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
        public Client(int capacity, boolean needKey) { this.queue = new ArrayBlockingQueue<>(capacity); this.needKey = needKey; }
    }

    private final CopyOnWriteArrayList<Client> clients = new CopyOnWriteArrayList<>();
    private final int capacity;
    private final Listener listener;
    private final AtomicInteger published = new AtomicInteger();
    private int publishedSeen;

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
        for (Client c : clients) {
            c.queue.clear();
            c.queue.offer(CLOSE);
        }
    }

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
    public void serve(Socket socket, OutputStream os, byte[] header, boolean waitForKeyframe) {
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
        }, waitForKeyframe);
    }

    /** Hands queued chunks to {@code sink} until the viewer leaves or {@link #closeAll} is called. */
    public void serve(Socket socket, Sink sink, boolean waitForKeyframe) {
        Client c = new Client(capacity, waitForKeyframe);
        try {
            clients.add(c);
            if (listener != null) listener.onChange(waitForKeyframe);
            while (!socket.isClosed()) {
                Chunk chunk = c.queue.poll(1, TimeUnit.SECONDS);
                if (chunk == null) continue;
                if (chunk == CLOSE) break;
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
