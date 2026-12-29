package com.miroir.plugin.voice;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

public class PitchShifterTest {
    /**
     * Ten seconds of 48 kHz stereo in a tenth of that: a phone is slower than this machine, so
     * this is far from its limit. The search over every place and sample took 2.5 s here.
     */
    @Test
    public void tenSecondsTakeLittleTime() {
        for (int semitones : new int[]{12, -12, 4}) {
            PitchShifter p = new PitchShifter(48000, 2);
            float[] block = new float[960 * 2];
            double ratio = Math.pow(2, semitones / 12.0);
            long started = System.nanoTime();
            for (int b = 0; b < 500; b++) {
                for (int i = 0; i < 960; i++) {
                    // A voice-like mix, so the search can't settle at once
                    int n = b * 960 + i;
                    float v = (float) (Math.sin(n * 0.0251) * .4 + Math.sin(n * 0.0713) * .2 + Math.sin(n * 0.31) * .1);
                    block[2 * i] = v;
                    block[2 * i + 1] = -v;
                }
                p.process(block, 960, ratio);
            }
            long ms = (System.nanoTime() - started) / 1_000_000;
            assertTrue(semitones + " semitones: 10 s of sound took " + ms + " ms", ms < 1000);
        }
    }
}
