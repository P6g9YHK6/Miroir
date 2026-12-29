package com.miroir.gate;

import android.media.AudioFormat;

import com.miroir.core.AudioStep;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class GateTest {
    private static final int RATE = 48000, BLOCK = 960;
    private static final int PCM16 = AudioFormat.ENCODING_PCM_16BIT, FLOAT = AudioFormat.ENCODING_PCM_FLOAT;

    private static double amp(double db) { return Math.pow(10, db / 20); }

    /** A 440 Hz tone on every channel, each span its own level in dBFS, null for silence. */
    private static float[] tone(int channels, double[] seconds, Double[] db) {
        int n = 0;
        for (double s : seconds) n += (int) (s * RATE);
        float[] out = new float[n * channels];
        int i = 0;
        for (int k = 0; k < seconds.length; k++) {
            double a = db[k] == null ? 0 : amp(db[k]);
            for (int end = i + (int) (seconds[k] * RATE); i < end; i++)
                for (int c = 0; c < channels; c++) out[i * channels + c] = (float) (a * Math.sin(2 * Math.PI * 440 * i / RATE));
        }
        return out;
    }

    private static float[] run(AudioStep step, float[] in, int enc, int channels) {
        int size = Pcm.size(enc);
        byte[] b = new byte[in.length * size];
        for (int i = 0; i < in.length; i++) Pcm.put(b, i * size, enc, in[i]);
        int block = BLOCK * channels * size;
        byte[] buf = new byte[block];
        for (int at = 0; at < b.length; at += block) {
            int n = Math.min(block, b.length - at);
            System.arraycopy(b, at, buf, 0, n);
            step.process(buf, n, enc, RATE, channels);
            System.arraycopy(buf, 0, b, at, n);
        }
        float[] out = new float[in.length];
        for (int i = 0; i < out.length; i++) out[i] = Pcm.get(b, i * size, enc);
        return out;
    }

    private static float peak(float[] s, int channels, double from, double to) {
        float p = 0;
        for (int i = (int) (from * RATE) * channels; i < (int) (to * RATE) * channels; i++) p = Math.max(p, Math.abs(s[i]));
        return p;
    }

    private static AudioStep gate(int db) {
        AudioStep g = new GateMod().step();
        g.set(String.valueOf(db));
        return g;
    }

    @Test
    public void underTheThresholdIsSilence() {
        for (int enc : new int[]{PCM16, FLOAT, AudioFormat.ENCODING_PCM_8BIT}) {
            float[] out = run(gate(-40), tone(2, new double[]{1}, new Double[]{-46.0}), enc, 2);
            assertEquals(0f, peak(out, 2, 0, 1), 0f);
        }
    }

    @Test
    public void opensFastHoldsThenCloses() {
        // Silence, a tone over the threshold for half a second, then hiss under it
        float[] in = tone(2, new double[]{0.2, 0.5, 1}, new Double[]{null, -20.0, -60.0});
        float[] out = run(gate(-40), in, PCM16, 2);
        // Open within the 2 ms attack, the tone as it was
        for (int i = (int) (0.205 * RATE) * 2; i < (int) (0.7 * RATE) * 2; i++) assertEquals(in[i], out[i], 1e-4f);
        // Held 150 ms past the tone's end: the hiss still comes through
        assertEquals(peak(in, 2, 0.7, 0.84), peak(out, 2, 0.7, 0.84), 1e-4f);
        // Then gone within 100 ms more
        assertEquals(0f, peak(out, 2, 0.96, 1.7), 0f);
        // And fading in between, not cut
        float fading = peak(out, 2, 0.88, 0.9);
        assertTrue(String.valueOf(fading), fading > 0 && fading < peak(in, 2, 0.88, 0.9));
    }

    @Test
    public void justUnderTheThresholdDoesNotChatter() {
        // Opened by -30, then 4 dB under the -35 threshold: it stays open, hysteresis
        float[] in = tone(1, new double[]{0.3, 1.5}, new Double[]{-30.0, -39.0});
        float[] out = run(gate(-35), in, FLOAT, 1);
        assertEquals(peak(in, 1, 0.3, 1.8), peak(out, 1, 0.3, 1.8), 1e-5f);
        // Without the louder start, the same level never opens it
        float[] alone = run(gate(-35), tone(1, new double[]{1}, new Double[]{-39.0}), FLOAT, 1);
        assertEquals(0f, peak(alone, 1, 0, 1), 0f);
        // Brief dips shorter than the hold don't close it
        float[] dips = tone(1, new double[]{0.2, 0.1, 0.2, 0.1, 0.2}, new Double[]{-20.0, null, -20.0, null, -20.0});
        float[] gated = run(gate(-35), dips, PCM16, 1);
        for (int i = (int) (0.01 * RATE); i < dips.length; i++) assertEquals(dips[i], gated[i], 1e-4f);
    }

    @Test
    public void eachStepHasItsOwnState() {
        AudioStep open = gate(-40);
        run(open, tone(1, new double[]{0.5}, new Double[]{-10.0}), PCM16, 1);
        float[] quiet = tone(1, new double[]{0.05}, new Double[]{-50.0});
        // The opened one still holds; a fresh one stays shut
        assertTrue(peak(run(open, quiet, PCM16, 1), 1, 0, 0.05) > 0);
        assertEquals(0f, peak(run(gate(-40), quiet, PCM16, 1), 1, 0, 0.05), 0f);
    }

    @Test
    public void valuesAreDecibels() {
        AudioStep g = new GateMod().step();
        assertEquals("-50", g.value());
        g.set("-37");
        assertEquals("-35", g.value());
        g.set("-200");
        assertEquals("-80", g.value());
        g.set("0");
        assertEquals("-10", g.value());
        g.set("loud");
        assertEquals("-50", g.value());
        g.levels(new int[]{-60});
        assertEquals(-60, g.levels()[0]);
        assertEquals("\u221260 dB", g.levelText(-60));
    }
}
