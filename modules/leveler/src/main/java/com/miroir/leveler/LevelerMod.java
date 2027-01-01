package com.miroir.leveler;

import android.content.Context;

import com.miroir.core.AudioMod;
import com.miroir.core.AudioStep;

import java.util.Arrays;
import java.util.List;

/** Loud and quiet parts brought closer: a compressor with make-up gain, then a limiter so nothing clips. */
public final class LevelerMod implements AudioMod {
    @Override public String id() { return "leveler"; }
    @Override public String label() { return "Leveler"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "leveler_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "leveler_hint"); }
    @Override public AudioStep step() { return new Leveler(); }

    /**
     * One leveler: "light", "medium" or "strong". Each keeps a -6 dBFS peak where it is and lifts
     * what's quieter; below -50 dBFS the lift fades out, so hiss and silence stay down.
     */
    static final class Leveler implements AudioStep {
        static final String[] STRENGTHS = {"light", "medium", "strong"};
        static final float[] THRESHOLD_DB = {-18, -24, -30};
        static final float[] RATIO = {2, 3, 4};
        static final float FLOOR_DB = -50;
        /** The limiter's ceiling, -1 dBFS. */
        static final float CEILING = 0.891f;
        static final float ATTACK_MS = 10, RELEASE_MS = 300, LIMIT_RELEASE_MS = 50;

        volatile int strength = 1;
        // Per step: the level heard so far, the limiter's gain, and coefficients for the rate
        private float env, limit = 1f;
        private static final int CURVE_EVERY = 16;
        private int untilCurve;
        private float target, curve = -1;
        private int rate;
        private float attack, release, limitRelease;

        @Override public String value() { return STRENGTHS[strength]; }

        @Override
        public void set(String value) {
            int i = Arrays.asList(STRENGTHS).indexOf(value == null ? "" : value.trim());
            strength = i >= 0 ? i : 1;
        }

        @Override public String summary(Context c) { return picks(c).get(strength); }

        @Override
        public List<String> picks(Context c) {
            return Arrays.asList(com.miroir.core.Words.get(c, "leveler_light"), com.miroir.core.Words.get(c, "leveler_medium"),
                com.miroir.core.Words.get(c, "leveler_strong"));
        }

        @Override public int picked() { return strength; }

        @Override
        public void pick(int i) {
            if (i >= 0 && i < STRENGTHS.length) strength = i;
        }

        /** Its gain in dB for a level in dBFS: the curve, before the limiter. */
        static float gainDb(int strength, float levelDb) {
            float t = THRESHOLD_DB[strength], r = RATIO[strength];
            float makeup = (-6 - t) * (1 - 1 / r);
            float g = levelDb < FLOOR_DB ? Math.max(0, makeup - (FLOOR_DB - levelDb)) : makeup;
            if (levelDb > t) g -= (levelDb - t) * (1 - 1 / r);
            return g;
        }

        @Override
        public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) {
            if (bytes <= 0 || channels <= 0 || rate <= 0) return;
            if (rate != this.rate) {
                this.rate = rate;
                attack = coefficient(ATTACK_MS, rate);
                release = coefficient(RELEASE_MS, rate);
                limitRelease = coefficient(LIMIT_RELEASE_MS, rate);
            }
            int s = strength, size = Pcm.size(encoding), frame = size * channels;
            for (int i = 0; i + frame <= bytes; i += frame) {
                // Channels together, so the sound doesn't lean
                float peak = 0;
                for (int c = 0; c < channels; c++) peak = Math.max(peak, Math.abs(Pcm.get(pcm, i + c * size, encoding)));
                env += (peak > env ? attack : release) * (peak - env);
                // The curve every CURVE_EVERY frames (a third of a millisecond), eased towards in
                // between: log10 and pow on every frame cost three times as much, for no audible change
                if (--untilCurve <= 0) {
                    untilCurve = CURVE_EVERY;
                    float db = (float) (20 * Math.log10(Math.max(env, 1e-6f)));
                    target = (float) Math.pow(10, gainDb(s, db) / 20);
                    if (curve < 0) curve = target;
                }
                curve += (target - curve) * (1f / CURVE_EVERY);
                float gain = curve;
                // The limiter: down at once to the ceiling, back up slowly
                limit += limitRelease * (1 - limit);
                float out = peak * gain;
                if (out * limit > CEILING) limit = CEILING / out;
                gain *= limit;
                if (gain == 1f) continue;
                for (int c = 0; c < channels; c++) {
                    int at = i + c * size;
                    Pcm.put(pcm, at, encoding, Pcm.get(pcm, at, encoding) * gain);
                }
            }
        }

        private static float coefficient(float ms, int rate) {
            return (float) (1 - Math.exp(-1000.0 / (ms * rate)));
        }
    }
}
