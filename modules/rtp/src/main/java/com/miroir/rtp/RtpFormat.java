package com.miroir.rtp;

import com.miroir.core.Rtp;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** RTP for RTSP: H.264 by RFC 6184, Opus, and PCM as L16. */
public final class RtpFormat implements Rtp {
    @Override public String id() { return "rtp"; }
    @Override public String label() { return "RTP"; }
    @Override public List<String> carries() { return Collections.unmodifiableList(Arrays.asList("h264", "opus", "pcm")); }
    @Override public String route() { return "rtsp://\u2026/live"; }

    @Override public Track track(int payloadType, int clockRate, int ssrc, int firstSeq) {
        return new RtpPacketizer(payloadType, clockRate, ssrc, firstSeq);
    }
}
