package com.miroir.mono;

import android.content.Context;
import android.media.AudioFormat;

import com.miroir.core.AudioMod;
import com.miroir.core.AudioStep;

/** Every channel the same: their average, so nothing clips. Stereo stays two channels. */
public final class MonoMod implements AudioMod {
    @Override public String id() { return "mono"; }
    @Override public String label() { return "Mono"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "mono_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "mono_hint"); }

    @Override
    public AudioStep step() {
        return new AudioStep() {
            @Override public String value() { return ""; }
            @Override public void set(String value) {}
            @Override public String summary(Context c) { return ""; }
            @Override public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) { mix(pcm, bytes, encoding, channels); }
        };
    }

    static void mix(byte[] pcm, int bytes, int encoding, int channels) {
        if (channels < 2 || bytes <= 0) return;
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            for (int f = 0; f + 4 * channels <= bytes; f += 4 * channels) {
                float sum = 0;
                for (int i = f; i < f + 4 * channels; i += 4)
                    sum += Float.intBitsToFloat((pcm[i] & 0xff) | (pcm[i + 1] & 0xff) << 8 | (pcm[i + 2] & 0xff) << 16 | pcm[i + 3] << 24);
                int v = Float.floatToRawIntBits(sum / channels);
                for (int i = f; i < f + 4 * channels; i += 4) {
                    pcm[i] = (byte) v; pcm[i + 1] = (byte) (v >> 8); pcm[i + 2] = (byte) (v >> 16); pcm[i + 3] = (byte) (v >> 24);
                }
            }
        } else if (encoding == AudioFormat.ENCODING_PCM_8BIT) {
            for (int f = 0; f + channels <= bytes; f += channels) {
                int sum = 0;
                for (int i = f; i < f + channels; i++) sum += (pcm[i] & 0xff) - 128;
                byte v = (byte) (128 + Math.round(sum / (float) channels));
                for (int i = f; i < f + channels; i++) pcm[i] = v;
            }
        } else {
            for (int f = 0; f + 2 * channels <= bytes; f += 2 * channels) {
                int sum = 0;
                for (int i = f; i < f + 2 * channels; i += 2) sum += (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
                int s = Math.round(sum / (float) channels);
                for (int i = f; i < f + 2 * channels; i += 2) {
                    pcm[i] = (byte) s;
                    pcm[i + 1] = (byte) (s >> 8);
                }
            }
        }
    }
}
