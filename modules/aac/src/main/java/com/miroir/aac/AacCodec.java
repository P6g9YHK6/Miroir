package com.miroir.aac;

import com.miroir.core.AudioCodec;

/**
 * AAC-LC, for {@code /live.mp4} in browsers that can't play Opus in MP4 (Safari) and for TVs.
 * Opened on demand, while such a viewer watches, at the rate the sound is recorded.
 */
public final class AacCodec implements AudioCodec {
    @Override public String id() { return "aac"; }
    @Override public String label() { return "AAC"; }
    @Override public String name() { return "aac"; }
    /** Any: it takes the recording's own rate. */
    @Override public int sampleRate() { return 0; }
    @Override public boolean onDemand() { return true; }

    @Override
    public Encoder open(int channels, Outputs out) throws Exception {
        throw new UnsupportedOperationException("AAC takes the recording's rate: open(rate, channels, out)");
    }

    @Override
    public Encoder open(int rate, int channels, Outputs out) throws Exception {
        AacStreamer s = new AacStreamer(rate, channels, out.live);
        try {
            s.start();
        } catch (Exception e) {
            s.stop();
            throw e;
        }
        return s;
    }
}
