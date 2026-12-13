package com.miroir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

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
        Client(int capacity, boolean needKey) { this.queue = new ArrayBlockingQueue<>(capacity); this.needKey = needKey; }
    }

    private final CopyOnWriteArrayList<Client> clients = new CopyOnWriteArrayList<>();
    private final int capacity;
    private final Listener listener;

    FanOut(int capacity, Listener listener) {
        this.capacity = capacity;
        this.listener = listener;
    }

    int size() { return clients.size(); }

    /** Queues a chunk for every viewer. Viewers waiting for a keyframe skip anything else. */
    void publish(byte[] data, boolean key) {
        Chunk chunk = new Chunk(data, key);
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

    /**
     * Writes {@code header} and then queued chunks to {@code os} until the viewer leaves or
     * {@link #closeAll} is called. Runs on the caller's thread.
     */
    void serve(Socket socket, OutputStream os, byte[] header, boolean waitForKeyframe) {
        Client c = new Client(capacity, waitForKeyframe);
        try {
            os.write(header);
            os.flush();
            clients.add(c);
            if (listener != null) listener.onChange(waitForKeyframe);
            while (!socket.isClosed()) {
                Chunk chunk = c.queue.poll(1, TimeUnit.SECONDS);
                if (chunk == null) continue;
                if (chunk == CLOSE) break;
                os.write(chunk.data);
                os.flush();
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
