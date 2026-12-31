package com.miroir.hls;

import com.miroir.core.FanOut;
import com.miroir.core.Format;
import com.miroir.core.Hub;
import com.miroir.core.SoundListener;
import com.miroir.core.SoundTrack;
import com.miroir.core.VideoListener;
import com.miroir.core.Fmp4Muxer;
import com.miroir.core.FrameDelay;
import com.miroir.core.LiveSound;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * HLS: {@code /live.m3u8}, a live playlist of short fMP4 segments (H.264 and AAC) for players
 * that read HLS, such as Safari opening the link, VLC or hls.js. Segments start at the
 * encoder's keyframes; only the last few are kept.
 */
public final class HlsFormat implements Format, VideoListener, SoundListener {
    static final String PLAYLIST = "/live.m3u8", INIT = "/live-init.mp4", SEGMENT = "/live.m4s";
    /** A player reads the playlist about every target duration: gone after a few without */
    static final long GONE_MS = 4L * HlsRing.TARGET_S * 1000 + 2000;

    /** Milliseconds that only count up */
    public interface Clock { long ms(); }

    private final Clock clock;
    private Hub hub;
    private final HlsRing ring = new HlsRing();
    // Touched by the encoder's thread only
    private final FrameDelay delay = new FrameDelay();
    private volatile boolean dropHeld;
    private volatile Fmp4Muxer muxer;
    private volatile LiveSound sound;
    private final Map<String, Watcher> watchers = new HashMap<>();

    private static final class Watcher {
        final int viewer;
        long seenMs;
        Watcher(int viewer) { this.viewer = viewer; }
    }

    public HlsFormat() { this(android.os.SystemClock::uptimeMillis); }

    HlsFormat(Clock clock) { this.clock = clock; }

    @Override public String id() { return "hls"; }
    @Override public String label() { return "HLS"; }
    @Override public List<String> carries() { return Arrays.asList("h264", "aac"); }
    @Override public List<String> paths() { return Arrays.asList(PLAYLIST, INIT, SEGMENT); }
    @Override public String link() { return PLAYLIST; }
    @Override public void attach(Hub hub) { this.hub = hub; }

    // ---- The encoders' output ------------------------------------------------------------

    @Override public void videoFormat(byte[] sps, byte[] pps, int width, int height) {
        Fmp4Muxer m = new Fmp4Muxer(sps, pps, width, height);
        muxer = m;
        newRun();
    }

    /** The picture has a gap: a new run, from the next keyframe. */
    @Override public void videoResumed() {
        dropHeld = true;
        newRun();
    }

    /** The old encoder's held frame goes; its format starts a new run, players go on through the discontinuity. */
    @Override public void videoReplaced() { dropHeld = true; }

    private void newRun() {
        Fmp4Muxer m = muxer;
        if (m == null) return;
        LiveSound s = sound;
        ring.restart(m.initSegment(s != null ? s.sound : null));
        // The new run starts at a keyframe: on a still screen the next one may be far off
        Hub h = hub;
        if (h != null && !watchers.isEmpty()) h.requestKeyframe();
    }

    @Override public void videoFrame(byte[] frame, int length, long ptsUs, boolean key) {
        Fmp4Muxer m = muxer;
        if (m == null) return;
        if (dropHeld) {
            dropHeld = false;
            delay.clear();
        }
        delay.offer(frame, length, ptsUs, key, (f, len, pts, duration, k) -> {
            Hub h = hub;
            if (h == null || h.paused() || viewers() == 0) return;
            if (ring.video(m.fragment(f, 0, len, pts, duration, k), pts, duration, k)) h.requestKeyframe();
        });
        if (key && viewers() > 0) ring.keyArrived();
    }

    @Override public void soundPacket(SoundTrack track, byte[] packet, int samples, long ptsUs) {
        if (!"aac".equals(track.codec)) return;
        LiveSound s = sound;
        if (s == null || s.track != track) {
            // A new encoder: the segments from the next keyframe name its track
            if (viewers() == 0) return;
            s = useSound(track);
        }
        s.add(packet, samples, ptsUs);
    }

    @Override public void soundEnded(String codec) {
        if (!"aac".equals(codec) || sound == null) return;
        sound = null;
        newRun();
    }

    private synchronized LiveSound useSound(SoundTrack track) {
        LiveSound s = sound;
        if (s != null && s.track == track) return s;
        s = new LiveSound(track, Fmp4Muxer.Sound.aac(track.config, track.rate, track.channels), f -> {
            Hub h = hub;
            if (h != null && !h.paused()) ring.sound(f);
        });
        sound = s;
        newRun();
        return s;
    }

    // ---- Viewers -------------------------------------------------------------------------

    @Override public void serve(String path, Socket socket, Map<String, String> headers, String query) throws IOException {
        try {
            if (INIT.equals(path)) {
                byte[] init = ring.init((int) number(query, "run"));
                if (init == null) hub.httpError(socket, 404, "Not Found");
                else send(socket, "video/mp4", init);
            } else if (SEGMENT.equals(path)) {
                seen(socket, headers);
                HlsRing.Segment s = ring.segment(number(query, "n"));
                if (s == null) hub.httpError(socket, 404, "Not Found");
                else send(socket, "video/mp4", s.data);
            } else {
                if (hub.awaitVideo(socket) == null) return;
                seen(socket, headers);
                // The first segment takes up to a keyframe interval and a bit
                if (!ring.await(3000L * HlsRing.TARGET_S + 2000)) { hub.httpError(socket, 503, "Encoder not ready"); return; }
                send(socket, "application/vnd.apple.mpegurl", ring.playlist(kept(query)).getBytes(StandardCharsets.UTF_8));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private static void send(Socket socket, String type, byte[] body) throws IOException {
        socket.setTcpNoDelay(true);
        OutputStream os = socket.getOutputStream();
        os.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
            + "\r\nCache-Control: no-cache\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
        os.write(body);
        os.flush();
        FanOut.BYTES_SENT.addAndGet(body.length);
    }

    /** A player read the playlist or a segment: it watches until it stops for {@link #GONE_MS}. */
    private void seen(Socket socket, Map<String, String> headers) {
        String who = socket.getInetAddress().getHostAddress();
        boolean first;
        synchronized (this) {
            Watcher w = watchers.get(who);
            first = w == null;
            if (first) {
                w = new Watcher(hub.viewerJoined(socket, headers, "HLS"));
                watchers.put(who, w);
            }
            w.seenMs = clock.ms();
            if (first && watchers.size() == 1) {
                hub.soundWanted("aac", true);
                hub.event("HLS player connected");
            }
        }
        if (!first) return;
        // The sound first, so the first segments already carry it
        SoundTrack t = hub.sound("aac");
        if (t != null) useSound(t);
        hub.viewersChanged(true);
        // Its first segment starts at a keyframe
        hub.requestKeyframe();
    }

    /** Players that stopped reading are let go; the segments go with the last one. */
    @Override public synchronized int viewers() {
        if (watchers.isEmpty()) return 0;
        long now = clock.ms();
        for (Iterator<Watcher> i = watchers.values().iterator(); i.hasNext(); ) {
            Watcher w = i.next();
            if (now - w.seenMs < GONE_MS) continue;
            i.remove();
            hub.viewerLeft(w.viewer);
        }
        if (watchers.isEmpty()) {
            ring.clear();
            hub.soundWanted("aac", false);
            hub.event("HLS player gone");
        }
        return watchers.size();
    }

    @Override public boolean wantsSound() { return viewers() > 0; }

    /** Frames viewers never got are referenced next: a new run from the next keyframe. */
    @Override public void restart() {
        if (viewers() == 0) return;
        newRun();
        Hub h = hub;
        if (h != null) h.requestKeyframe();
    }

    /** Players come back by themselves on their next read. */
    @Override public synchronized void closeAll() {
        for (Watcher w : watchers.values()) hub.viewerLeft(w.viewer);
        if (!watchers.isEmpty()) hub.soundWanted("aac", false);
        watchers.clear();
        ring.clear();
    }

    // ---- Addresses -----------------------------------------------------------------------

    /** A number in {@code query}, -1 without. */
    static long number(String query, String key) {
        for (String pair : query.split("&")) {
            if (!pair.startsWith(key + "=")) continue;
            try {
                return Long.parseLong(pair.substring(key.length() + 1));
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return -1;
    }

    /** What of {@code query} goes on to the segments' addresses: all but their own numbers and t. */
    static String kept(String query) {
        List<String> out = new ArrayList<>();
        for (String pair : query.split("&")) {
            if (pair.isEmpty() || pair.startsWith("n=") || pair.startsWith("run=") || pair.startsWith("t=")) continue;
            // Only what an address can carry as is: nothing can break out of the playlist's line
            if (!pair.matches("[A-Za-z0-9._~%+=-]+")) continue;
            out.add(pair);
        }
        return String.join("&", out);
    }
}
