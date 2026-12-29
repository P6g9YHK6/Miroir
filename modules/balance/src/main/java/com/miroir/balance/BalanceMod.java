package com.miroir.balance;

import android.content.Context;
import android.media.AudioFormat;

import com.miroir.core.AudioMod;
import com.miroir.core.AudioStep;

/**
 * Left/right balance, linear: the far side is lowered in proportion, the near side stays as it
 * is, so the middle is untouched and nothing gets louder. Mono sound is left alone.
 */
public final class BalanceMod implements AudioMod {
    @Override public String id() { return "balance"; }
    @Override public String label() { return "Balance"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "balance_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "balance_hint"); }
    @Override public AudioStep step() { return new Balance(); }

    /** One balance: "-100" left only, "0" the middle, "100" right only. */
    static final class Balance implements AudioStep {
        volatile int balance;

        @Override public String value() { return String.valueOf(balance); }

        @Override
        public void set(String value) {
            try {
                balance = Math.max(-100, Math.min(100, Math.round(Integer.parseInt(value.trim()) / 5f) * 5));
            } catch (RuntimeException e) {
                balance = 0;
            }
        }

        @Override public String summary(Context c) { return levelText(balance); }

        @Override public int[] levels() { return new int[]{balance}; }

        @Override
        public void levels(int[] l) {
            if (l != null && l.length > 0) set(String.valueOf(l[0]));
        }

        @Override public String[] levelNames(Context c) { return new String[]{com.miroir.core.Words.get(c, "balance_name")}; }
        @Override public int levelMin() { return -100; }
        @Override public int levelMax() { return 100; }
        @Override public int levelStep() { return 5; }
        @Override public String levelText(int v) { return v < 0 ? "L " + -v : v > 0 ? "R " + v : "0"; }
        @Override public String levelEnd(int v) { return levelText(v); }

        /** The left and right gains for a balance. */
        static float left(int b) { return b > 0 ? (100 - b) / 100f : 1f; }

        static float right(int b) { return b < 0 ? (100 + b) / 100f : 1f; }

        /** The first two channels are front left and right; others (centre, bass) are left alone. */
        @Override
        public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) {
            int b = balance;
            if (b == 0 || channels < 2 || bytes <= 0) return;
            int size = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : encoding == AudioFormat.ENCODING_PCM_8BIT ? 1 : 2;
            int frame = size * channels;
            // Only the far side changes
            int off = b > 0 ? 0 : size;
            float g = b > 0 ? left(b) : right(b);
            for (int i = off; i + size <= bytes; i += frame) {
                if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                    int v = Float.floatToRawIntBits(g * Float.intBitsToFloat((pcm[i] & 0xff) | (pcm[i + 1] & 0xff) << 8 | (pcm[i + 2] & 0xff) << 16 | pcm[i + 3] << 24));
                    pcm[i] = (byte) v; pcm[i + 1] = (byte) (v >> 8); pcm[i + 2] = (byte) (v >> 16); pcm[i + 3] = (byte) (v >> 24);
                } else if (encoding == AudioFormat.ENCODING_PCM_8BIT) {
                    pcm[i] = (byte) (128 + Math.round(((pcm[i] & 0xff) - 128) * g));
                } else {
                    int s = Math.round((short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8)) * g);
                    pcm[i] = (byte) s;
                    pcm[i + 1] = (byte) (s >> 8);
                }
            }
        }
    }
}
