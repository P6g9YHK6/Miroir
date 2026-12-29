package com.miroir.gate;

import android.content.Context;

import com.miroir.core.AudioMod;
import com.miroir.core.AudioStep;

/** A noise gate: while the sound stays under a threshold, silence. */
public final class GateMod implements AudioMod {
    @Override public String id() { return "gate"; }
    @Override public String label() { return "Noise gate"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "gate_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "gate_hint"); }
    @Override public AudioStep step() { return new Gate(); }

    /**
     * One gate: its threshold in dBFS, "-50" by default. It opens in 2 ms once a peak reaches the
     * threshold, stays open while the sound is within 6 dB under it, then after 150 ms more fades
     * shut over 100 ms: words and notes aren't cut into pieces.
     */
    static final class Gate implements AudioStep {
        static final int MIN_DB = -80, MAX_DB = -10, STEP_DB = 5;
        static final float ATTACK_MS = 2, HOLD_MS = 150, RELEASE_MS = 100, HYSTERESIS_DB = 6;

        volatile int thresholdDb = -50;
        // Per step: open or not, frames left to hold, and the gain now
        private boolean open;
        private int hold;
        private float gain;
        private int rate, holdFrames;
        private float up, down;

        @Override public String value() { return String.valueOf(thresholdDb); }

        @Override
        public void set(String value) {
            try {
                thresholdDb = Math.max(MIN_DB, Math.min(MAX_DB, Math.round(Integer.parseInt(value.trim()) / (float) STEP_DB) * STEP_DB));
            } catch (RuntimeException e) {
                thresholdDb = -50;
            }
        }

        @Override public String summary(Context c) { return levelText(thresholdDb); }

        @Override public int[] levels() { return new int[]{thresholdDb}; }

        @Override
        public void levels(int[] l) {
            if (l != null && l.length > 0) set(String.valueOf(l[0]));
        }

        @Override public String[] levelNames(Context c) { return new String[]{com.miroir.core.Words.get(c, "gate_threshold")}; }
        @Override public int levelMin() { return MIN_DB; }
        @Override public int levelMax() { return MAX_DB; }
        @Override public int levelStep() { return STEP_DB; }

        @Override
        public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) {
            if (bytes <= 0 || channels <= 0 || rate <= 0) return;
            if (rate != this.rate) {
                this.rate = rate;
                holdFrames = Math.round(HOLD_MS * rate / 1000);
                up = 1000f / (ATTACK_MS * rate);
                down = 1000f / (RELEASE_MS * rate);
            }
            float opens = (float) Math.pow(10, thresholdDb / 20.0), closes = opens * (float) Math.pow(10, -HYSTERESIS_DB / 20.0);
            int size = Pcm.size(encoding), frame = size * channels;
            for (int i = 0; i + frame <= bytes; i += frame) {
                float peak = 0;
                for (int c = 0; c < channels; c++) peak = Math.max(peak, Math.abs(Pcm.get(pcm, i + c * size, encoding)));
                if (peak >= (open ? closes : opens)) {
                    open = true;
                    hold = holdFrames;
                } else if (open && --hold <= 0) {
                    open = false;
                }
                gain = open ? Math.min(1f, gain + up) : Math.max(0f, gain - down);
                if (gain == 1f) continue;
                for (int c = 0; c < channels; c++) {
                    int at = i + c * size;
                    Pcm.put(pcm, at, encoding, gain == 0f ? 0f : Pcm.get(pcm, at, encoding) * gain);
                }
            }
        }
    }
}
