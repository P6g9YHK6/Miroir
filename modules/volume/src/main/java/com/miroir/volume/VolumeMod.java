package com.miroir.volume;

import android.content.Context;

import com.miroir.core.AudioMod;
import com.miroir.core.AudioStep;
import com.miroir.core.SoundMix;

/** Everything before it louder or quieter, in percent: at 0, silence (and nothing before it is recorded). */
public final class VolumeMod implements AudioMod {
    @Override public String id() { return "volume"; }
    @Override public String label() { return "Volume"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "volume_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "volume_hint"); }
    @Override public AudioStep step() { return new Volume(); }

    /** One volume: "100" as it is, "0" silent, up to "200" twice as loud. */
    static final class Volume implements AudioStep {
        volatile int percent = 100;

        @Override public String value() { return String.valueOf(percent); }

        @Override
        public void set(String value) {
            try {
                percent = Math.max(0, Math.min(200, Math.round(Integer.parseInt(value.trim()) / 5f) * 5));
            } catch (RuntimeException e) {
                percent = 100;
            }
        }

        @Override public String summary(Context c) { return levelText(percent); }

        @Override public int[] levels() { return new int[]{percent}; }

        @Override
        public void levels(int[] l) {
            if (l != null && l.length > 0) set(String.valueOf(l[0]));
        }

        @Override public String[] levelNames(Context c) { return new String[]{com.miroir.core.Words.get(c, "volume_name")}; }
        @Override public int levelMin() { return 0; }
        @Override public int levelMax() { return 200; }
        @Override public int levelStep() { return 5; }
        @Override public String levelText(int v) { return v + " %"; }
        @Override public String levelEnd(int v) { return v + " %"; }

        @Override public boolean silences() { return percent == 0; }

        @Override
        public void process(byte[] pcm, int bytes, int encoding, int rate, int channels) {
            int p = percent;
            if (p == 0) SoundMix.silence(pcm, bytes, encoding);
            else SoundMix.gain(pcm, bytes, encoding, p / 100f);
        }
    }
}
