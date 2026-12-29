package com.miroir.plugin.srt;

import android.annotation.SuppressLint;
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
    private final int title;
    private volatile Hub hub;
    private volatile Sender sender;
    private volatile String badUrl;
    private volatile Sender.Picture picture;

    SrtTarget(PluginContext context) {
        Context c = context.context();
        @SuppressLint("DiscouragedApi")
        int t = c.getResources().getIdentifier("plugin_srt_title", "string", c.getPackageName());
        title = t;
    }

    @Override public String id() { return "srt"; }
    @Override public String label() { return "SRT"; }
    @Override public int title() { return title; }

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
        if (now != null) s.videoFormat(now.sps, now.pps);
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
