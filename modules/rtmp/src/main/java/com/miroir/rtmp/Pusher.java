package com.miroir.rtmp;

import com.miroir.core.ErrorReporter;
import com.miroir.core.FanOut;
import com.miroir.core.Hub;
import com.miroir.core.CodecConfig;
import com.miroir.core.Nals;
import com.miroir.core.Push;
import com.miroir.core.SoundTrack;

import java.io.IOException;
import java.util.ArrayDeque;

/**
 * Keeps one server fed: connects, sends the frames and sound as they come, and connects again
 * after a failure, waiting longer each time up to {@link #MAX_WAIT_MS}.
 */
final class Pusher {
    static final long FIRST_WAIT_MS = 1000, MAX_WAIT_MS = 30_000;
    /** Live this long, the next failure waits the shortest time again */
    static final long STEADY_MS = 30_000;
    /** About two seconds at a high bitrate: more waiting means a slow network, and a new start from a keyframe */
    static final int MAX_QUEUED = 2 << 20;

    /** What the encoder settled on, sent as a sequence header before the next keyframe */
    static final class Picture {
        final CodecConfig config;
        final int width, height;

        Picture(byte[] sps, byte[] pps, int width, int height) {
            this(CodecConfig.h264(sps, pps), width, height);
        }

        Picture(CodecConfig config, int width, int height) {
            this.config = config;
            this.width = width;
            this.height = height;
        }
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
    private final RtmpUrl where;
    private final Hub hub;
    private final Thread thread;
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private int queued;
    private volatile boolean stopped, live;
    private volatile Push.State state = Push.State.CONNECTING;
    private volatile String error;
    private volatile long kbps;
    private volatile Picture picture;
    // The encoder's thread only
    private final Nals nals = new Nals();
    private boolean waitKey = true;
    private long dropsTold;

    Pusher(String url, String key, RtmpUrl where, Hub hub) {
        this.url = url;
        this.key = key;
        this.where = where;
        this.hub = hub;
        thread = new Thread(this::run, "RTMP");
        thread.setDaemon(true);
    }

    void start() { thread.start(); }

    /** Ends the stream on the server, waiting a moment for it. */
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

    // ---- From the encoders ---------------------------------------------------------------

    void videoFormat(byte[] sps, byte[] pps, int width, int height) {
        videoConfig(CodecConfig.h264(sps, pps), width, height);
    }

    void videoConfig(CodecConfig config, int width, int height) {
        picture = new Picture(config, width, height);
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
        byte[] body = Flv.frame(p.config.codec, frame, length, key, nals);
        if (body == null) return;
        waitKey = false;
        if (!offer(new Item(true, key, ptsUs, body, null, p))) {
            waitKey = true;
            hub.requestKeyframe();
        }
    }

    void soundPacket(SoundTrack track, byte[] packet, long ptsUs) {
        if (!live || hub.paused() || track.config == null) return;
        offer(new Item(false, false, ptsUs, Flv.aacFrame(packet, track.channels), track, null));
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
                    ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "RTMP: the network can't keep up, frames dropped");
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

    // ---- The connection ------------------------------------------------------------------

    private void run() {
        long wait = FIRST_WAIT_MS;
        while (!stopped) {
            RtmpSession s = null;
            long liveAt = 0;
            String failed;
            try {
                Picture now = picture;
                s = RtmpSession.open(where, now != null && now.config.isH265());
                synchronized (queue) {
                    queue.clear();
                    queued = 0;
                }
                liveAt = System.currentTimeMillis();
                error = null;
                state = Push.State.LIVE;
                live = true;
                ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "RTMP: live on " + where.where());
                hub.requestKeyframe();
                hub.sound("aac");
                pump(s);
                failed = null;
            } catch (IOException e) {
                failed = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            } catch (InterruptedException e) {
                failed = null;
            }
            live = false;
            kbps = 0;
            if (s != null) {
                if (stopped) s.finish();
                else s.close();
            }
            if (stopped) break;
            if (failed == null) failed = "Connection lost";
            if (!key.isEmpty()) failed = failed.replace(key, "…");
            if (liveAt > 0 && System.currentTimeMillis() - liveAt > STEADY_MS) wait = FIRST_WAIT_MS;
            error = failed;
            state = Push.State.RETRYING;
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "RTMP: " + failed + " (" + where.where() + "), again in " + wait / 1000 + " s");
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                break;
            }
            wait = Math.min(wait * 2, MAX_WAIT_MS);
            state = Push.State.CONNECTING;
        }
        state = Push.State.OFF;
        if (stopped) ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "RTMP: stopped");
    }

    /** Sends until stopped; throws when the connection fails. */
    private void pump(RtmpSession s) throws IOException, InterruptedException {
        long base = -1, lastVideo = 0, lastAudio = 0, soundAt = 0, measuredAt = System.currentTimeMillis(), sentThen = s.sent();
        Picture sentPicture = null;
        SoundTrack sentTrack = null;
        String sentMeta = null;
        while (!stopped) {
            Item it = take(500);
            String f = s.failure();
            if (f != null) throw new IOException(f);
            long now = System.currentTimeMillis();
            if (now - measuredAt >= 1000) {
                long sent = s.sent();
                kbps = (sent - sentThen) * 8 / (now - measuredAt);
                FanOut.BYTES_SENT.addAndGet(sent - sentThen);
                sentThen = sent;
                measuredAt = now;
                // The AAC encoder rests without anyone asking: asked again while no sound comes
                if (sentTrack == null && now - soundAt > 2000) {
                    soundAt = now;
                    hub.sound("aac");
                }
            }
            if (it == null) continue;
            if (base < 0) base = it.ptsUs;
            long ms = Math.max(0, (it.ptsUs - base) / 1000);
            if (it.video) {
                Picture p = it.picture;
                if (p != sentPicture) {
                    // A new sequence header only at a keyframe, which the frames after it need
                    if (!it.key) continue;
                    sentMeta = metadata(s, sentMeta, p, sentTrack);
                    s.video(Math.max(ms, lastVideo), Flv.config(p.config));
                    sentPicture = p;
                }
                lastVideo = Math.max(ms, lastVideo);
                s.video(lastVideo, it.body);
            } else {
                if (it.track != sentTrack) {
                    sentMeta = metadata(s, sentMeta, sentPicture, it.track);
                    s.audio(Math.max(ms, lastAudio), Flv.aacConfig(it.track.config, it.track.channels));
                    sentTrack = it.track;
                }
                lastAudio = Math.max(ms, lastAudio);
                s.audio(lastAudio, it.body);
            }
        }
    }

    /** onMetaData again when what it says changed. */
    private static String metadata(RtmpSession s, String was, Picture p, SoundTrack t) throws IOException {
        String now = (p != null ? p.config.codec + p.width + "x" + p.height : "") + "/" + (t != null ? t.rate + "x" + t.channels : "");
        if (now.equals(was)) return was;
        s.metadata(Flv.metadata(p != null ? p.width : 0, p != null ? p.height : 0, 0,
            t != null ? t.rate : 0, t != null ? t.channels : 0, p != null && p.config.isH265()));
        return now;
    }
}
