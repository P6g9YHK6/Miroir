package com.miroir.rtp;

import com.miroir.core.Rtp;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** RTP for RTSP: H.264 by RFC 6184, Opus, and PCM as L16. */
public final class RtpFormat implements Rtp {
    /** Every viewer's tracks, until they close. */
    private final List<RtpPacketizer> tracks = new CopyOnWriteArrayList<>();

    @Override public String id() { return "rtp"; }
    @Override public String label() { return "RTP"; }
    @Override public List<String> carries() { return Collections.unmodifiableList(Arrays.asList("h264", "h265", "opus", "pcm")); }
    @Override public String route() { return "rtsp://\u2026/live"; }

    @Override public Track track(int payloadType, int clockRate, int ssrc, int firstSeq) {
        RtpPacketizer t = new RtpPacketizer(payloadType, clockRate, ssrc, firstSeq);
        tracks.add(t);
        return t;
    }

    @Override public boolean reportsPace() { return true; }

    /** The worst track: frames lost for a backed-up connection, or packets its viewer reports lost. */
    @Override public float worstDelivered() {
        float worst = -1;
        for (RtpPacketizer t : tracks) {
            if (t.closed()) { tracks.remove(t); continue; }
            float d = t.delivered();
            if (d >= 0) worst = worst < 0 ? d : Math.min(worst, d);
        }
        return worst;
    }
}
