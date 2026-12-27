package com.miroir.opus;

import android.os.Build;

import com.miroir.core.AudioCodec;

/** Opus: WebM for the viewer page, RTP for RTSP, and the sound of {@code /live.mp4}. Android 10 and up. */
public final class OpusCodec implements AudioCodec {
    @Override public String id() { return "opus"; }
    @Override public String label() { return "Opus"; }
    @Override public String name() { return "opus"; }
    @Override public int sampleRate() { return OpusStreamer.SAMPLE_RATE; }

    /** Samples in an Opus packet at 48 kHz, from its first byte (RFC 6716, section 3.1). */
    public static int samples(byte toc) {
        int config = (toc & 0xff) >> 3;
        int frame;
        if (config < 12) frame = new int[]{480, 960, 1920, 2880}[config & 3];      // SILK
        else if (config < 16) frame = (config & 1) == 0 ? 480 : 960;               // hybrid
        else frame = new int[]{120, 240, 480, 960}[config & 3];                    // CELT
        // Packets of code 1 and 2 hold two frames; code 3 says how many in its next byte, rare here
        int code = toc & 3;
        return code == 0 ? frame : frame * 2;
    }

    @Override
    public Encoder open(int channels, Outputs out) throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw new UnsupportedOperationException("needs Android 10");
        OpusStreamer s = new OpusStreamer(channels, out.stream, out.packets);
        s.setLive(out.live);
        try {
            s.start();
        } catch (Exception e) {
            s.stop();
            throw e;
        }
        return s;
    }
}
