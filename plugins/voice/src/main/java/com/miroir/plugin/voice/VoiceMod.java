package com.miroir.plugin.voice;

import android.content.Context;
import android.media.AudioFormat;

import com.miroir.core.AudioMod;
import com.miroir.core.AudioStep;
import com.miroir.core.PluginContext;

/** A voice changer: the pitch up or down by semitones, the speed the same. */
final class VoiceMod implements AudioMod {
    private final PluginContext context;

    VoiceMod(PluginContext context) { this.context = context; }

    @Override public String id() { return "voice"; }
    @Override public String label() { return "Voice changer"; }
    @Override public String name(Context c) { return context.text("plugin_voice_name"); }
    @Override public String hint(Context c) { return context.text("plugin_voice_hint"); }
    @Override public AudioStep step() { return new Voice(context); }

    /** One voice changer: its pitch in semitones, "-12" to "12", "4" by default. */
    static final class Voice implements AudioStep {
        static final int MAX = 12;
        private final PluginContext context;
        volatile int semitones = 4;
        private PitchShifter shifter;
        private int rate, channels;
        private float[] block = new float[0];

        Voice(PluginContext context) { this.context = context; }

        @Override public String value() { return String.valueOf(semitones); }

        @Override
        public void set(String value) {
            try {
                semitones = Math.max(-MAX, Math.min(MAX, Integer.parseInt(value.trim())));
            } catch (RuntimeException e) {
                semitones = 4;
            }
        }

        @Override public String summary(Context c) { return context.text("plugin_voice_semitones", levelEnd(semitones)); }
        @Override public int[] levels() { return new int[]{semitones}; }

        @Override
        public void levels(int[] l) {
            if (l != null && l.length > 0) set(String.valueOf(l[0]));
        }

        @Override public String[] levelNames(Context c) { return new String[]{context.text("plugin_voice_pitch")}; }
        @Override public int levelMin() { return -MAX; }
        @Override public int levelMax() { return MAX; }
        @Override public String levelText(int v) { return context.text("plugin_voice_semitones", levelEnd(v)); }

        @Override
        public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) {
            int st = semitones;
            if (st == 0 || bytes <= 0 || channels <= 0 || rate <= 0) return;
            if (shifter == null || rate != this.rate || channels != this.channels) {
                this.rate = rate;
                this.channels = channels;
                shifter = new PitchShifter(rate, channels);
            }
            int size = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : encoding == AudioFormat.ENCODING_PCM_8BIT ? 1 : 2;
            int frames = bytes / (size * channels), n = frames * channels;
            if (block.length < n) block = new float[n];
            float[] x = block;
            // 16-bit, nearly always, without a test per sample
            if (size == 2) for (int k = 0, i = 0; k < n; k++, i += 2) x[k] = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8)) * (1 / 32768f);
            else for (int k = 0; k < n; k++) x[k] = read(pcm, k * size, encoding);
            shifter.process(x, frames, Math.pow(2, st / 12.0));
            if (size == 2) {
                for (int k = 0, i = 0; k < n; k++, i += 2) {
                    float y = x[k] * 32768f;
                    int v = y >= 32767f ? 32767 : y <= -32768f ? -32768 : (int) (y + (y < 0 ? -.5f : .5f));
                    pcm[i] = (byte) v;
                    pcm[i + 1] = (byte) (v >> 8);
                }
            } else for (int k = 0; k < n; k++) write(pcm, k * size, encoding, x[k]);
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
