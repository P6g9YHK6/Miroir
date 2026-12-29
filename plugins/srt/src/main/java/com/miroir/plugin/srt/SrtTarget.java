package com.miroir.plugin.srt;

import android.content.Context;

import com.miroir.core.ErrorReporter;
import com.miroir.core.Hub;
import com.miroir.core.Part;
import com.miroir.core.PluginContext;
import com.miroir.core.Push;
import com.miroir.core.SoundListener;
import com.miroir.core.SoundTrack;
import com.miroir.core.VideoListener;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * SRT: the stream pushed to a server such as MediaMTX, SRS or FFmpeg, in MPEG-TS with H.264 and
 * AAC, beside RTMP and WHIP. The stream id is never logged.
 */
final class SrtTarget implements Push, VideoListener, SoundListener {
    private volatile Hub hub;
    private volatile Sender sender;
    private volatile String badUrl;
    private volatile Sender.Picture picture;

    private final PluginContext context;

    SrtTarget(PluginContext context) { this.context = context; }

    @Override public String id() { return "srt"; }
    @Override public String label() { return "SRT"; }

    /** As any push's, with its own words: the address and its stream id */
    @Override
    public List<com.miroir.core.Setting> settings() {
        return Arrays.asList(
            com.miroir.core.Setting.toggle("push_srt", null, true).hint("plugin_srt_hint"),
            com.miroir.core.Setting.text("push_srt_url", "rtmp_url_label", true).example("plugin_srt_example").schemes("srt://"),
            com.miroir.core.Setting.secret("push_srt_key", "plugin_srt_key"),
            com.miroir.core.Setting.status("state"));
    }
    @Override public String title(Context c) { return context.text("plugin_srt_title"); }

    @Override public Map<String, List<String>> plays() {
        return Collections.singletonMap(TsMuxer.ID, Arrays.asList("h264", "aac"));
    }

    @Override public List<Part.Use> worksWith() {
        return Part.Use.list(new Part.Use("FFmpeg", "", true),
            new Part.Use("MediaMTX, SRS, OBS", "", false));
    }

    @Override public void attach(Hub hub) { this.hub = hub; }

    @Override public void detach() {
        stop();
        hub = null;
    }

    @Override public synchronized void start(String url, String key) {
        String k = key == null ? "" : key.trim();
        Sender s = sender;
        if (s != null && s.url.equals(url) && s.key.equals(k)) return;
        stop();
        Hub h = hub;
        if (h == null || url == null || url.trim().isEmpty()) return;
        StringBuilder why = new StringBuilder();
        SrtUrl where = SrtUrl.parse(url, k, why);
        if (where == null) {
            badUrl = why.toString();
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "SRT: " + why);
            return;
        }
        badUrl = null;
        s = new Sender(url, k, where, h);
        Sender.Picture now = picture;
        if (now != null) s.videoConfig(now.config);
        sender = s;
        // Before the first frame: H.264, the capture and the sound stay on while it pushes
        h.needH264(id(), true);
        h.pushing(id(), true);
        h.soundWanted("aac", true);
        s.start();
    }

    @Override public void stop() {
        Sender s;
        synchronized (this) {
            s = sender;
            sender = null;
            badUrl = null;
        }
        if (s == null) return;
        s.stop();
        Hub h = hub;
        if (h == null) return;
        h.soundWanted("aac", false);
        h.pushing(id(), false);
        h.needH264(id(), false);
    }

    @Override public State state() {
        Sender s = sender;
        return s == null ? State.OFF : s.state();
    }

    @Override public long kbps() {
        Sender s = sender;
        return s == null ? 0 : s.kbps();
    }

    @Override public String error() {
        if (badUrl != null) return badUrl;
        Sender s = sender;
        return s == null ? null : s.error();
    }

    /** H.264, or H.265 in its MPEG-TS (stream type 0x24) */
    @Override public boolean takes(String codec) { return "h264".equals(codec) || "h265".equals(codec); }

    @Override public void videoConfig(com.miroir.core.CodecConfig config, int width, int height) {
        picture = new Sender.Picture(config);
        Sender s = sender;
        if (s != null) s.videoConfig(config);
    }

    @Override public void videoFormat(byte[] sps, byte[] pps, int width, int height) {
        picture = new Sender.Picture(sps, pps);
        Sender s = sender;
        if (s != null) s.videoFormat(sps, pps);
    }

    @Override public void videoFrame(byte[] frame, int length, long ptsUs, boolean key) {
        Sender s = sender;
        if (s != null) s.videoFrame(frame, length, ptsUs, key);
    }

    @Override public void soundPacket(SoundTrack track, byte[] packet, int samples, long ptsUs) {
        Sender s = sender;
        if (s != null && "aac".equals(track.codec)) s.soundPacket(track, packet, ptsUs);
    }
}
