package com.miroir.delay;

import android.content.Context;
import android.media.AudioFormat;

import com.miroir.core.AudioMod;
import com.miroir.core.AudioStep;

/** Lip sync: the sound held back so it lines up with a picture that arrives late (a TV, H.264). */
public final class DelayMod implements AudioMod {
    @Override public String id() { return "delay"; }
    @Override public String label() { return "Sound delay"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "delay_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "delay_hint"); }
    @Override public AudioStep step() { return new Delay(); }

    /** One delay, in ms: "0" to "1000", by 10. */
    static final class Delay implements AudioStep {
        static final int MAX_MS = 1000;
        /** A change of delay fades from the old to the new over this long: no click. */
        static final int FADE_MS = 20;

        volatile int ms = 200;
        // The ring, as floats from -1 to 1, sized for the longest delay at the current format
        private float[] ring = new float[0];
        private int rate, channels, encoding, frames, w;
        // Delay in frames now, and the one being faded to over fade frames
        private int now, next, faded, fade;

        @Override public String value() { return String.valueOf(ms); }

        @Override
        public void set(String value) {
            try {
                ms = Math.max(0, Math.min(MAX_MS, Math.round(Integer.parseInt(value.trim()) / 10f) * 10));
            } catch (RuntimeException e) {
                ms = 200;
            }
        }

        @Override public String summary(Context c) { return levelText(ms); }

        @Override public int[] levels() { return new int[]{ms}; }

        @Override
        public void levels(int[] l) {
            if (l != null && l.length > 0) set(String.valueOf(l[0]));
        }

        @Override public String[] levelNames(Context c) { return new String[]{com.miroir.core.Words.get(c, "delay_name")}; }
        @Override public int levelMin() { return 0; }
        @Override public int levelMax() { return MAX_MS; }
        @Override public int levelStep() { return 10; }
        @Override public String levelText(int v) { return v + " ms"; }
        @Override public String levelEnd(int v) { return v + " ms"; }

        @Override
        public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) {
            if (bytes <= 0 || channels <= 0 || rate <= 0) return;
            int target = (int) ((long) ms * rate / 1000);
            if (rate != this.rate || channels != this.channels || encoding != this.encoding) reset(rate, channels, encoding, target);
            int size = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : encoding == AudioFormat.ENCODING_PCM_8BIT ? 1 : 2;
            int n = bytes / (size * channels);
            float[] r = ring;
            for (int f = 0, i = 0; f < n; f++) {
                if (faded >= fade && target != now) {
                    next = target;
                    faded = 0;
                }
                boolean fading = next != now;
                float t = fading ? (faded + 1) / (float) fade : 0f;
                int base = w * channels;
                int a = ((w - now + frames) % frames) * channels, b = ((w - next + frames) % frames) * channels;
                for (int ch = 0; ch < channels; ch++, i += size) {
                    r[base + ch] = read(pcm, i, encoding);
                    float y = r[a + ch];
                    if (fading) y += (r[b + ch] - y) * t;
                    write(pcm, i, encoding, y);
                }
                w = (w + 1) % frames;
                if (fading && ++faded >= fade) now = next;
            }
        }

        /** A new format: an empty ring, at the delay asked, and silence until it fills. */
        private void reset(int rate, int channels, int encoding, int target) {
            this.rate = rate;
            this.channels = channels;
            this.encoding = encoding;
            frames = (int) ((long) MAX_MS * rate / 1000) + 1;
            ring = new float[frames * channels];
            w = 0;
            now = next = target;
            fade = Math.max(1, rate * FADE_MS / 1000);
            faded = fade;
        }

        static float read(byte[] p, int i, int encoding) {
            if (encoding == AudioFormat.ENCODING_PCM_FLOAT)
                return Float.intBitsToFloat((p[i] & 0xff) | (p[i + 1] & 0xff) << 8 | (p[i + 2] & 0xff) << 16 | p[i + 3] << 24);
            if (encoding == AudioFormat.ENCODING_PCM_8BIT) return ((p[i] & 0xff) - 128) / 128f;
            return (short) ((p[i] & 0xff) | (p[i + 1] << 8)) / 32768f;
        }

        static void write(byte[] p, int i, int encoding, float y) {
            if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                int v = Float.floatToRawIntBits(y);
                p[i] = (byte) v; p[i + 1] = (byte) (v >> 8); p[i + 2] = (byte) (v >> 16); p[i + 3] = (byte) (v >> 24);
            } else if (encoding == AudioFormat.ENCODING_PCM_8BIT) {
                p[i] = (byte) (Math.max(-128, Math.min(127, Math.round(y * 128))) + 128);
            } else {
                int s = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(y * 32768)));
                p[i] = (byte) s;
                p[i + 1] = (byte) (s >> 8);
            }
        }
    }
}
