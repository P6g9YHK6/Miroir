package com.miroir.plugin.srt;

import com.miroir.core.ErrorReporter;
import com.miroir.core.FanOut;
import com.miroir.core.Hub;
import com.miroir.core.Push;
import com.miroir.core.SoundTrack;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Keeps one SRT server fed, as RTMP's pusher does: connects, sends the frames and sound in
 * MPEG-TS as they come, and connects again after a failure, waiting longer each time.
 */
final class Sender {
    static final long FIRST_WAIT_MS = 1000, MAX_WAIT_MS = 30_000, STEADY_MS = 30_000;
    static final int MAX_QUEUED = 2 << 20, CONNECT_MS = 5000;

    /** What the encoder settled on */
    static final class Picture {
        final com.miroir.core.CodecConfig config;

        Picture(byte[] sps, byte[] pps) { this(com.miroir.core.CodecConfig.h264(sps, pps)); }

        Picture(com.miroir.core.CodecConfig config) { this.config = config; }
    }

    private static final class Item {
        final boolean video, key;
        final long ptsUs;
        final byte[] body;
        final SoundTrack track;
        final Picture picture;

        Item(boolean video, boolean key, long ptsUs, byte[] body, SoundTrack track, Picture picture) {
            this.video = video;
            this.key = key;
            this.ptsUs = ptsUs;
            this.body = body;
            this.track = track;
            this.picture = picture;
        }
    }

    final String url, key;
    private final SrtUrl where;
    private final Hub hub;
    private final Thread thread;
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private int queued;
    private volatile boolean stopped, live;
    private volatile Push.State state = Push.State.CONNECTING;
    private volatile String error;
    private volatile long kbps;
    private volatile Picture picture;
    private volatile SrtConnection connection;
    // The encoder's thread only
    private boolean waitKey = true;
    private long dropsTold;

    Sender(String url, String key, SrtUrl where, Hub hub) {
        this.url = url;
        this.key = key;
        this.where = where;
        this.hub = hub;
        thread = new Thread(this::run, "SRT");
        thread.setDaemon(true);
    }

    void start() { thread.start(); }

    void stop() {
        stopped = true;
        synchronized (queue) { queue.notifyAll(); }
        thread.interrupt();
        try {
            thread.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    Push.State state() { return stopped ? Push.State.OFF : state; }

    String error() { return error; }

    long kbps() { return state == Push.State.LIVE ? kbps : 0; }

    void videoFormat(byte[] sps, byte[] pps) { videoConfig(com.miroir.core.CodecConfig.h264(sps, pps)); }

    void videoConfig(com.miroir.core.CodecConfig config) {
        picture = new Picture(config);
        waitKey = true;
    }

    void videoFrame(byte[] frame, int length, long ptsUs, boolean key) {
        if (!live) {
            waitKey = true;
            return;
        }
        // Frames skipped while paused: the next ones would reference them
        if (hub.paused()) {
            waitKey = true;
            return;
        }
        Picture p = picture;
        if (p == null || (waitKey && !key)) return;
        waitKey = false;
        // The encoder's buffer is reused two frames later
        if (!offer(new Item(true, key, ptsUs, Arrays.copyOf(frame, length), null, p))) {
            waitKey = true;
            hub.requestKeyframe();
        }
    }

    void soundPacket(SoundTrack track, byte[] packet, long ptsUs) {
        if (!live || hub.paused() || track.config == null || track.config.length < 2) return;
        offer(new Item(false, false, ptsUs, packet, track, null));
    }

    /** False when the network fell behind: everything waiting is dropped. */
    private boolean offer(Item it) {
        synchronized (queue) {
            if (queued + it.body.length > MAX_QUEUED) {
                queue.clear();
                queued = 0;
                long now = System.currentTimeMillis();
                if (now - dropsTold > 10_000) {
                    dropsTold = now;
                    ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "SRT: the network can't keep up, frames dropped");
                }
                return false;
            }
            queue.add(it);
            queued += it.body.length;
            queue.notifyAll();
            return true;
        }
    }

    private Item take(long ms) throws InterruptedException {
        synchronized (queue) {
            if (queue.isEmpty() && !stopped) queue.wait(ms);
            Item it = queue.poll();
            if (it != null) queued -= it.body.length;
            return it;
        }
    }

    private void run() {
        long wait = FIRST_WAIT_MS;
        while (!stopped) {
            SrtConnection c = null;
            long liveAt = 0;
            String failed;
            try {
                c = SrtConnection.open(where, CONNECT_MS);
                connection = c;
                synchronized (queue) {
                    queue.clear();
                    queued = 0;
                }
                liveAt = System.currentTimeMillis();
                error = null;
                state = Push.State.LIVE;
                live = true;
                ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "SRT: live on " + where.where());
                hub.requestKeyframe();
                hub.sound("aac");
                pump(c);
                failed = null;
            } catch (IOException e) {
                failed = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            } catch (InterruptedException e) {
                failed = null;
            }
            live = false;
            kbps = 0;
            connection = null;
            if (c != null) c.close();
            if (stopped) break;
            if (failed == null) failed = "Connection lost";
            if (!key.isEmpty()) failed = failed.replace(key, "…");
            if (liveAt > 0 && System.currentTimeMillis() - liveAt > STEADY_MS) wait = FIRST_WAIT_MS;
            error = failed;
            state = Push.State.RETRYING;
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "SRT: " + failed + " (" + where.where() + "), again in " + wait / 1000 + " s");
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                break;
            }
            wait = Math.min(wait * 2, MAX_WAIT_MS);
            state = Push.State.CONNECTING;
        }
        state = Push.State.OFF;
        if (stopped) ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "SRT: stopped");
    }

    /** Sends until stopped; throws when the connection fails. */
    private void pump(SrtConnection c) throws IOException, InterruptedException {
        Ts ts = new Ts();
        ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
        long base = -1, soundAt = 0, measuredAt = System.currentTimeMillis(), sentThen = c.sent();
        SoundTrack track = null;
        while (!stopped) {
            Item it = take(500);
            long now = System.currentTimeMillis();
            c.idle();
            if (now - measuredAt >= 1000) {
                long sent = c.sent();
                kbps = (sent - sentThen) * 8 / (now - measuredAt);
                FanOut.BYTES_SENT.addAndGet(sent - sentThen);
                sentThen = sent;
                measuredAt = now;
                // The AAC encoder rests without anyone asking: asked again while no sound comes
                if (track == null && now - soundAt > 2000) {
                    soundAt = now;
                    hub.sound("aac");
                }
            }
            if (it == null) continue;
            // From the first keyframe on: sound before it is dropped
            if (base < 0) {
                if (!it.video) continue;
                base = it.ptsUs;
            }
            if (it.ptsUs < base) continue;
            long pts = 90_000 + (it.ptsUs - base) * 9 / 100;
            out.reset();
            if (it.video) {
                ts.video(it.body, it.body.length, pts, it.key, it.picture.config, out);
            } else {
                track = it.track;
                ts.sound(true);
                ts.audio(it.body, pts, it.track.config, it.track.channels, out);
            }
            byte[] b = out.toByteArray();
            for (int at = 0; at < b.length; at += SrtConnection.PAYLOAD) {
                c.send(b, at, Math.min(SrtConnection.PAYLOAD, b.length - at));
            }
        }
    }
}
