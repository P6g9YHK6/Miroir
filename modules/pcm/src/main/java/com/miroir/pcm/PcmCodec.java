package com.miroir.pcm;

import com.miroir.core.AudioCodec;
import com.miroir.core.SoundTrack;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** The recording as it is, for RTSP: RTP's L16, 16-bit big-endian, at the recording's own rate. */
public final class PcmCodec implements AudioCodec {
    @Override public String id() { return "pcm"; }
    @Override public String label() { return "PCM"; }
    @Override public String name() { return "pcm"; }
    @Override public int sampleRate() { return 0; }

    @Override public Encoder open(int channels, Outputs out) { return open(0, channels, 16, out); }

    @Override public Encoder open(int rate, int channels, int bits, Outputs out) {
        return new Encoder() {
            @Override public void feed(byte[] pcm, int length, long ptsUs) {
                if (out.packets == null || out.packets.size() == 0) return;
                byte[] samples = l16(pcm, length, bits);
                out.packets.publish(AudioCodec.timed(ptsUs, samples, 0, samples.length), true);
            }
            @Override public void stop() {}
            @Override public SoundTrack track() { return new SoundTrack("pcm", rate, channels, null); }
        };
    }

    /** Captured samples as RTP's L16: 16-bit, big-endian. They come little-endian, as 8-bit, 16-bit or float. */
    static byte[] l16(byte[] pcm, int length, int bits) {
        if (bits == 8) {
            byte[] out = new byte[length * 2];
            for (int i = 0; i < length; i++) out[2 * i] = (byte) ((pcm[i] & 0xff) - 128);
            return out;
        }
        if (bits == 32) {
            int n = length / 4;
            byte[] out = new byte[n * 2];
            ByteBuffer in = ByteBuffer.wrap(pcm, 0, n * 4).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < n; i++) {
                int v = Math.round(Math.max(-1f, Math.min(1f, in.getFloat())) * 32767);
                out[2 * i] = (byte) (v >> 8);
                out[2 * i + 1] = (byte) v;
            }
            return out;
        }
        int n = length / 2;
        byte[] out = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            out[2 * i] = pcm[2 * i + 1];
            out[2 * i + 1] = pcm[2 * i];
        }
        return out;
    }
}
