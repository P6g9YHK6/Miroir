package com.miroir.rtmp;

import com.miroir.core.ErrorReporter;
import com.miroir.core.Hub;
import com.miroir.core.Part;
import com.miroir.core.Push;
import com.miroir.core.SoundListener;
import com.miroir.core.SoundTrack;
import com.miroir.core.VideoListener;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * RTMP: the stream pushed to a server such as YouTube, Twitch, MediaMTX or nginx-rtmp, in H.264
 * and AAC, over TLS for rtmps://. The stream key is never logged.
 */
public final class RtmpTarget implements Push, VideoListener, SoundListener {
    private volatile Hub hub;
    private volatile Pusher pusher;
    private volatile String badUrl;
    /** The encoder's last format, for a push that starts after it */
    private volatile Pusher.Picture picture;


    @Override public String id() { return "rtmp"; }
    /** Its settings under the names they always had; a push's also as push_ and its id. */
    @Override public java.util.List<com.miroir.core.Setting> settings() { return java.util.Arrays.asList(com.miroir.core.Setting.toggle("rtmp", null, true, "push_rtmp").hint("rtmp_hint").view("switch_rtmp"), com.miroir.core.Setting.text("rtmp_url", "rtmp_url_label", true, "push_rtmp_url").example("rtmp_url_example").schemes("rtmp://", "rtmps://").view("edit_rtmp_url"), com.miroir.core.Setting.secret("rtmp_key", "rtmp_key_label", "push_rtmp_key").view("edit_rtmp_key"), com.miroir.core.Setting.status("state").view("tv_rtmp_state")); }
    @Override public String label() { return "RTMP"; }
    @Override public String title(android.content.Context c) { return com.miroir.core.Words.get(c, "rtmp_label"); }

    @Override public Map<String, List<String>> plays() {
        return Collections.singletonMap("flv", Arrays.asList("h264", "aac"));
    }

    @Override public List<Part.Use> worksWith() {
        return Part.Use.list(new Part.Use("YouTube, Twitch", "", false),
            new Part.Use("MediaMTX, nginx-rtmp", "", false),
            new Part.Use("OBS", "through a server", false),
            new Part.Use("FFmpeg", "", true));
    }

    @Override public void attach(Hub hub) { this.hub = hub; }

    @Override public void detach() {
        stop();
        hub = null;
    }

    @Override public synchronized void start(String url, String key) {
        String k = key == null ? "" : key.trim();
        Pusher p = pusher;
        if (p != null && p.url.equals(url) && p.key.equals(k)) return;
        stop();
        Hub h = hub;
        if (h == null || url == null || url.trim().isEmpty()) return;
        RtmpUrl where = RtmpUrl.parse(url, k);
        if (where == null) {
            badUrl = url;
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "RTMP: not an rtmp:// or rtmps:// address with a stream key");
            return;
        }
        badUrl = null;
        p = new Pusher(url, k, where, h);
        Pusher.Picture now = picture;
        if (now != null) p.videoConfig(now.config, now.width, now.height);
        pusher = p;
        // Before the first frame: H.264, the capture and the sound stay on while it pushes
        h.needH264(id(), true);
        h.pushing(id(), true);
        h.soundWanted("aac", true);
        p.start();
    }

    @Override public void stop() {
        Pusher p;
        synchronized (this) {
            p = pusher;
            pusher = null;
            badUrl = null;
        }
        if (p == null) return;
        p.stop();
        Hub h = hub;
        if (h == null) return;
        h.soundWanted("aac", false);
        h.pushing(id(), false);
        h.needH264(id(), false);
    }

    @Override public State state() {
        Pusher p = pusher;
        return p == null ? State.OFF : p.state();
    }

    @Override public long kbps() {
        Pusher p = pusher;
        return p == null ? 0 : p.kbps();
    }

    @Override public String error() {
        if (badUrl != null) return "Not an RTMP address";
        Pusher p = pusher;
        return p == null ? null : p.error();
    }

    // ---- The encoders' output ------------------------------------------------------------

    /** H.264, or H.265 by enhanced RTMP (FourCC hvc1) */
    @Override public boolean takes(String codec) { return "h264".equals(codec) || "h265".equals(codec); }

    @Override public void videoFormat(byte[] sps, byte[] pps, int width, int height) {
        videoConfig(com.miroir.core.CodecConfig.h264(sps, pps), width, height);
    }

    @Override public void videoConfig(com.miroir.core.CodecConfig config, int width, int height) {
        picture = new Pusher.Picture(config, width, height);
        Pusher p = pusher;
        if (p != null) p.videoConfig(config, width, height);
    }

    @Override public void videoFrame(byte[] frame, int length, long ptsUs, boolean key) {
        Pusher p = pusher;
        if (p != null) p.videoFrame(frame, length, ptsUs, key);
    }

    @Override public void soundPacket(SoundTrack track, byte[] packet, int samples, long ptsUs) {
        Pusher p = pusher;
        if (p != null && "aac".equals(track.codec)) p.soundPacket(track, packet, ptsUs);
    }
}
