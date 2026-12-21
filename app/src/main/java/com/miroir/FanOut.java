package com.miroir;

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
final class FanOut {

    interface Listener {
        /** A viewer joined, left, or needs a keyframe to continue. */
        void onChange(boolean needKeyframe);
    }

    private static final class Chunk {
        final byte[] data;
        final boolean key;
        Chunk(byte[] data, boolean key) { this.data = data; this.key = key; }
    }

    private static final Chunk CLOSE = new Chunk(new byte[0], true);

    private static final class Client {
        final ArrayBlockingQueue<Chunk> queue;
        volatile boolean needKey;
        /** Chunks written to this viewer, and how many of them {@link #worstDelivered} has seen. */
        volatile int sent;
        int sentSeen;
        boolean seen;
        Client(int capacity, boolean needKey) { this.queue = new ArrayBlockingQueue<>(capacity); this.needKey = needKey; }
    }

    private final CopyOnWriteArrayList<Client> clients = new CopyOnWriteArrayList<>();
    private final int capacity;
    private final Listener listener;
    private final AtomicInteger published = new AtomicInteger();
    private int publishedSeen;

    FanOut(int capacity, Listener listener) {
        this.capacity = capacity;
        this.listener = listener;
    }

    int size() { return clients.size(); }

    /** Queues a chunk for every viewer. Viewers waiting for a keyframe skip anything else. */
    void publish(byte[] data, boolean key) {
        Chunk chunk = new Chunk(data, key);
        published.incrementAndGet();
        boolean wantKey = false;
        for (Client c : clients) {
            if (c.needKey) {
                if (!key) continue;
                c.needKey = false;
            }
            if (!c.queue.offer(chunk)) {
                // Too far behind: drop the backlog and restart from the next keyframe
                c.queue.clear();
                c.needKey = true;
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
    synchronized float worstDelivered() {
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
    void restartFromKeyframe() {
        for (Client c : clients) {
            c.queue.clear();
            c.needKey = true;
        }
    }

    /** Ends every viewer's stream; their pages reconnect and get the new header. */
    void closeAll() {
        for (Client c : clients) {
            c.queue.clear();
            c.queue.offer(CLOSE);
        }
    }

    /** Where a viewer's chunks go, for viewers that aren't a plain stream of bytes (RTSP). */
    interface Sink { void write(byte[] chunk) throws IOException; }

    /**
     * Writes {@code header} and then queued chunks to {@code os} until the viewer leaves or
     * {@link #closeAll} is called. Runs on the caller's thread.
     */
    void serve(Socket socket, OutputStream os, byte[] header, boolean waitForKeyframe) {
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
    void serve(Socket socket, Sink sink, boolean waitForKeyframe) {
        Client c = new Client(capacity, waitForKeyframe);
        try {
            clients.add(c);
            if (listener != null) listener.onChange(waitForKeyframe);
            while (!socket.isClosed()) {
                Chunk chunk = c.queue.poll(1, TimeUnit.SECONDS);
                if (chunk == null) continue;
                if (chunk == CLOSE) break;
                sink.write(chunk.data);
                MiroirService.bytesSent.addAndGet(chunk.data.length);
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
