package com.miroir.mp4;

import com.miroir.core.LiveSound;

import com.miroir.core.FrameDelay;

import com.miroir.core.Fmp4Muxer;

import com.miroir.core.DeadlineStream;
import com.miroir.core.FanOut;
import com.miroir.core.Format;
import com.miroir.core.Hub;
import com.miroir.core.SoundListener;
import com.miroir.core.SoundTrack;
import com.miroir.core.VideoListener;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Fragmented MP4: {@code /video.mp4}, the picture for MediaSource players, and {@code /live.mp4},
 * picture and sound in one file for a single {@code <video>}, TVs and players.
 */
public final class Mp4Format implements Format, VideoListener, SoundListener {
    private Hub hub;
    private volatile Fmp4Muxer muxer;
    // Touched by the encoder's thread only
    private final FrameDelay delay = new FrameDelay();
    private volatile boolean dropHeld;
    // The muxer of the encoder just replaced: the next one goes on from it
    private volatile Fmp4Muxer before;
    // Nothing of the new encoder goes out before its keyframe
    private volatile boolean waitKey;
    // A viewer more than about a second behind starts again from the newest keyframe: a longer
    // queue only means seeing (and hearing) things late
    private final FanOut video = new FanOut(30, this::changed);
    // Picture and sound: frames and sound fragments, in the order they come
    private final FanOut live = new FanOut(60, this::changed);
    // The same with AAC, for browsers without Opus in MP4: encoded only while one watches
    private final FanOut liveAac = new FanOut(60, this::aacChanged);
    private volatile LiveSound opusSound, aacSound;

    @Override public String id() { return "mp4"; }
    @Override public String label() { return "MP4"; }
    @Override public boolean reportsPace() { return true; }
    @Override public List<String> carries() { return Arrays.asList("h264", "h265", "opus", "aac"); }
    /** /video.mp4 is the picture alone */
    @Override public List<String> carries(String path) {
        return "/video.mp4".equals(path) ? Arrays.asList("h264", "h265") : carries();
    }
    /** H.264 as avc1, H.265 as hvc1 */
    @Override public boolean takes(String codec) { return "h264".equals(codec) || "h265".equals(codec); }
    @Override public List<String> paths() { return Arrays.asList("/video.mp4", "/live.mp4"); }
    @Override public void attach(Hub hub) { this.hub = hub; }

    private void changed(boolean needKeyframe) {
        Hub h = hub;
        if (h != null) h.viewersChanged(needKeyframe);
    }

    private void aacChanged(boolean needKeyframe) {
        changed(needKeyframe);
        Hub h = hub;
        if (h != null) h.soundWanted("aac", liveAac.size() > 0);
    }

    // ---- The encoders' output ------------------------------------------------------------

    @Override
    public void videoConfig(com.miroir.core.CodecConfig config, int width, int height) {
        Fmp4Muxer was = before;
        before = null;
        if (was == null) {
            muxer = new Fmp4Muxer(config, width, height);
            return;
        }
        Fmp4Muxer m = was.next(config, width, height);
        // Viewers in get the new init segment before the new keyframe: MediaSource takes it in the same SourceBuffer
        video.newHeader(m.initSegment());
        LiveSound o = opusSound, a = aacSound;
        live.newHeader(o != null ? m.initSegment(o.sound) : null);
        liveAac.newHeader(a != null ? m.initSegment(a.sound) : null);
        muxer = m;
    }

    @Override public void videoResumed() { dropHeld = true; }

    /** The old encoder's held frame goes; TVs, which can't take a second init segment, load the stream again. */
    @Override public void videoReplaced() {
        dropHeld = true;
        waitKey = true;
        Fmp4Muxer m = muxer;
        if (m != null) before = m;
        // A viewer coming in now waits for the new one rather than start with the old init segment
        muxer = null;
        video.replaced();
        live.replaced();
        liveAac.replaced();
    }

    /**
     * Each frame is held until the next one arrives, so its fragment can carry its real
     * duration: frames come irregularly (a static screen only sends repeats), and with a fixed
     * duration the browser's timeline gets holes it stalls at. Costs at most one frame.
     */
    @Override
    public void videoFrame(byte[] frame, int length, long ptsUs, boolean key) {
        Fmp4Muxer m = muxer;
        if (m == null) return;
        if (dropHeld) {
            dropHeld = false;
            delay.clear();
        }
        delay.offer(frame, length, ptsUs, key, hub.paused() || viewers() == 0, (f, len, pts, duration, k) -> {
            // Nobody to send it to: not built
            if (hub.paused() || viewers() == 0) return;
            if (waitKey) {
                if (!k) return;
                waitKey = false;
            }
            byte[] fragment = m.fragment(f, 0, len, pts, duration, k);
            video.publish(fragment, k);
            live.publish(fragment, k);
            liveAac.publish(fragment, k);
        });
    }

    @Override
    public void soundPacket(SoundTrack track, byte[] packet, int samples, long ptsUs) {
        // Nobody listening in that codec: no fragments gathered to be thrown away
        if (!wantsSound(track.codec)) return;
        LiveSound l = liveSound(track);
        if (l != null) l.add(packet, samples, ptsUs);
    }

    @Override
    public void soundEnded(String codec) {
        // Their init segment named that sound
        if ("aac".equals(codec)) {
            aacSound = null;
            liveAac.closeAll();
        } else {
            opusSound = null;
            live.closeAll();
        }
    }

    /** The fragments of {@code track}'s sound, made anew when the encoder changed. */
    private LiveSound liveSound(SoundTrack track) {
        boolean aac = "aac".equals(track.codec);
        LiveSound l = aac ? aacSound : opusSound;
        if (l != null && l.track == track) return l;
        FanOut fan = aac ? liveAac : live;
        l = new LiveSound(track, aac ? Fmp4Muxer.Sound.aac(track.config, track.rate, track.channels)
            : Fmp4Muxer.Sound.opus(track.channels, 0), f -> {
                if (fan.size() > 0 && !hub.paused()) fan.publish(f, false);
            });
        if (aac) aacSound = l; else opusSound = l;
        // A header made for the sound before would name the wrong track
        fan.newHeader(null);
        return l;
    }

    // ---- Viewers -------------------------------------------------------------------------

    @Override
    public void serve(String path, Socket socket, Map<String, String> headers, String query) throws IOException {
        int viewer = 0;
        boolean withSound = "/live.mp4".equals(path);
        try {
            Hub.Video v = hub.awaitVideo(socket);
            if (v == null) return;
            Fmp4Muxer m = muxer;
            // A new encoder taking over: its format comes in a moment
            for (int i = 0; m == null && i < 40; i++) {
                Thread.sleep(50);
                m = muxer;
            }
            if (m == null) { hub.httpError(socket, 503, "Encoder not ready"); return; }
            // ?audio=aac: for browsers without Opus in MP4, and for any when the sound is PCM
            boolean wantAac = ("&" + query + "&").contains("&audio=aac&");
            SoundTrack track = withSound ? hub.sound(wantAac ? "aac" : "opus") : null;
            LiveSound sound = track != null ? liveSound(track) : null;
            FanOut fan = sound == null ? video : wantAac ? liveAac : live;
            byte[] init = sound != null ? m.initSegment(sound.sound) : m.initSegment();
            // A TV's player reads one init segment only: it loads the stream again after a turn
            boolean follows = !("&" + query).contains("&cast=");
            socket.setTcpNoDelay(true);
            OutputStream os = new DeadlineStream(socket, 64 * 1024);
            os.write(("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nX-Video-Codec: " + v.codec + "\r\n"
                + (withSound ? "X-Audio-Codec: " + (sound != null ? sound.sound.codec : "none") + "\r\n" : "")
                + "Cache-Control: no-cache\r\nConnection: keep-alive\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
            hub.event(withSound ? "Live MP4 client connected (" + (sound != null ? sound.sound.codec : "no sound") + ")"
                : "H.264 client connected");
            viewer = hub.viewerJoined(socket, headers, "H.264");
            fan.serve(socket, os, init, true, follows);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            hub.event(withSound ? "Live MP4 client disconnected" : "H.264 client disconnected");
        } finally {
            hub.viewerLeft(viewer);
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    @Override public int viewers() { return video.size() + live.size() + liveAac.size(); }

    @Override public boolean wantsSound() { return live.size() + liveAac.size() > 0; }

    @Override public boolean wantsSound(String codec) {
        return "aac".equals(codec) ? liveAac.size() > 0 : "opus".equals(codec) && live.size() > 0;
    }

    @Override
    public float worstDelivered() {
        float worst = -1;
        for (FanOut f : new FanOut[]{video, live, liveAac}) {
            float d = f.worstDelivered();
            if (d >= 0) worst = worst < 0 ? d : Math.min(worst, d);
        }
        return worst;
    }

    @Override
    public void restart() {
        video.restartFromKeyframe();
        live.restartFromKeyframe();
        liveAac.restartFromKeyframe();
    }

    @Override
    public void closeAll() {
        // A stream that starts over: no going on from the encoder before
        before = null;
        video.closeAll();
        live.closeAll();
        liveAac.closeAll();
    }
}
