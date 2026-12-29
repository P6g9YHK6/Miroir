package com.miroir.leveler;

import android.media.AudioFormat;

import com.miroir.core.AudioStep;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LevelerTest {
    private static final int RATE = 48000, BLOCK = 960;
    private static final int PCM16 = AudioFormat.ENCODING_PCM_16BIT, FLOAT = AudioFormat.ENCODING_PCM_FLOAT;

    /** A 440 Hz tone, {@code amp} of full scale, on every channel; amps[1] on the second channel if given. */
    private static float[] tone(double seconds, int channels, double... amps) {
        int n = (int) (seconds * RATE);
        float[] s = new float[n * channels];
        for (int i = 0; i < n; i++)
            for (int c = 0; c < channels; c++)
                s[i * channels + c] = (float) (amps[Math.min(c, amps.length - 1)] * Math.sin(2 * Math.PI * 440 * i / RATE));
        return s;
    }

    private static byte[] bytes(float[] s, int enc) {
        int size = Pcm.size(enc);
        byte[] b = new byte[s.length * size];
        for (int i = 0; i < s.length; i++) Pcm.put(b, i * size, enc, s[i]);
        return b;
    }

    private static float[] floats(byte[] b, int enc) {
        int size = Pcm.size(enc);
        float[] s = new float[b.length / size];
        for (int i = 0; i < s.length; i++) s[i] = Pcm.get(b, i * size, enc);
        return s;
    }

    /** Through the step in blocks, as the sound thread hands them over. */
    private static float[] run(AudioStep step, float[] in, int enc, int channels) {
        byte[] b = bytes(in, enc);
        int block = BLOCK * channels * Pcm.size(enc);
        byte[] buf = new byte[block];
        for (int at = 0; at < b.length; at += block) {
            int n = Math.min(block, b.length - at);
            System.arraycopy(b, at, buf, 0, n);
            step.process(buf, n, enc, RATE, channels);
            System.arraycopy(buf, 0, b, at, n);
        }
        return floats(b, enc);
    }

    /** The loudest sample of a channel between two times, in dBFS. */
    private static double peakDb(float[] s, int channels, int channel, double from, double to) {
        float p = 0;
        for (int i = (int) (from * RATE); i < (int) (to * RATE); i++) p = Math.max(p, Math.abs(s[i * channels + channel]));
        return 20 * Math.log10(Math.max(p, 1e-9));
    }

    private static double db(double amp) { return 20 * Math.log10(amp); }

    private static AudioStep leveler(String strength) {
        AudioStep l = new LevelerMod().step();
        l.set(strength);
        return l;
    }

    @Test
    public void loudStaysAndQuietIsRaised() {
        double loud = 0.5, quiet = 0.125;
        float[] a = run(leveler("medium"), tone(2, 1, loud), PCM16, 1);
        float[] b = run(leveler("medium"), tone(2, 1, quiet), PCM16, 1);
        double outLoud = peakDb(a, 1, 0, 1, 2), outQuiet = peakDb(b, 1, 0, 1, 2);
        assertEquals(db(loud), outLoud, 1);
        // -18 dBFS in, about -10 out: the 12 dB between them down to 4
        assertEquals(-10, outQuiet, 1.5);
        for (String s : new String[]{"light", "medium", "strong"}) {
            double gap = peakDb(run(leveler(s), tone(2, 1, loud), PCM16, 1), 1, 0, 1, 2)
                - peakDb(run(leveler(s), tone(2, 1, quiet), PCM16, 1), 1, 0, 1, 2);
            assertTrue(s + ": " + gap, gap < db(loud / quiet) - 4);
        }
        double strong = peakDb(run(leveler("strong"), tone(2, 1, loud), PCM16, 1), 1, 0, 1, 2)
            - peakDb(run(leveler("strong"), tone(2, 1, quiet), PCM16, 1), 1, 0, 1, 2);
        double light = peakDb(run(leveler("light"), tone(2, 1, loud), PCM16, 1), 1, 0, 1, 2)
            - peakDb(run(leveler("light"), tone(2, 1, quiet), PCM16, 1), 1, 0, 1, 2);
        assertTrue(strong < light);
    }

    @Test
    public void nothingClipsEvenAtTheStart() {
        // Silence then a full-scale tone: the lift from the silence must not push it past the ceiling
        float[] in = new float[RATE * 2];
        float[] t = tone(1, 1, 0.999);
        System.arraycopy(t, 0, in, RATE, t.length);
        for (int enc : new int[]{PCM16, FLOAT}) {
            float[] out = run(leveler("strong"), in, enc, 1);
            for (float v : out) assertTrue(enc + ": " + v, Math.abs(v) <= LevelerMod.Leveler.CEILING + 1e-4f);
        }
        // Float sound past full scale comes out under the ceiling too
        float[] hot = tone(1, 2, 1.0);
        for (int i = 0; i < hot.length; i++) hot[i] *= 3;
        float[] out = run(leveler("strong"), hot, FLOAT, 2);
        for (float v : out) assertTrue(String.valueOf(v), Math.abs(v) <= LevelerMod.Leveler.CEILING + 1e-4f);
    }

    @Test
    public void quietPartRisesAfterALoudOneWithinOneAndAHalfSeconds() {
        float[] in = new float[RATE * 3];
        float[] loud = tone(1, 1, 0.9), quiet = tone(2, 1, 0.1);
        System.arraycopy(loud, 0, in, 0, loud.length);
        System.arraycopy(quiet, 0, in, RATE, quiet.length);
        float[] out = run(leveler("medium"), in, PCM16, 1);
        double settled = peakDb(out, 1, 0, 2.5, 3);
        // Ducked right after the loud part, back up within one and a half seconds
        assertTrue(peakDb(out, 1, 0, 1.0, 1.02) < settled - 3);
        assertEquals(settled, peakDb(out, 1, 0, 2.4, 2.5), 1);
    }

    @Test
    public void silenceAndHissStayDown() {
        float[] out = run(leveler("strong"), new float[RATE], PCM16, 1);
        for (float v : out) assertEquals(0f, v, 0f);
        // -70 dBFS: under the floor, so not lifted by the make-up gain
        float[] hiss = run(leveler("strong"), tone(1, 1, db2amp(-70)), FLOAT, 1);
        assertEquals(-70, peakDb(hiss, 1, 0, 0.5, 1), 0.5);
    }

    private static double db2amp(double db) { return Math.pow(10, db / 20); }

    @Test
    public void channelsShareOneGainAndFormatsAgree() {
        float[] out = run(leveler("medium"), tone(2, 2, 0.5, 0.05), FLOAT, 2);
        double gap = peakDb(out, 2, 0, 1, 2) - peakDb(out, 2, 1, 1, 2);
        assertEquals(db(0.5 / 0.05), gap, 0.2);
        float[] six = run(leveler("medium"), tone(2, 6, 0.2), PCM16, 6);
        float[] one = run(leveler("medium"), tone(2, 1, 0.2), FLOAT, 1);
        assertEquals(peakDb(one, 1, 0, 1, 2), peakDb(six, 6, 5, 1, 2), 0.1);
        float[] eight = run(leveler("medium"), tone(2, 1, 0.2), AudioFormat.ENCODING_PCM_8BIT, 1);
        assertEquals(peakDb(one, 1, 0, 1, 2), peakDb(eight, 1, 0, 1, 2), 0.3);
    }

    @Test
    public void eachStepHasItsOwnState() {
        AudioStep a = leveler("medium"), b = leveler("medium");
        run(a, tone(1, 1, 0.9), PCM16, 1);
        float[] fresh = run(leveler("medium"), tone(0.05, 1, 0.1), PCM16, 1);
        float[] other = run(b, tone(0.05, 1, 0.1), PCM16, 1);
        for (int i = 0; i < fresh.length; i++) assertEquals(fresh[i], other[i], 0f);
    }

    @Test
    public void valuesAreOneWord() {
        AudioStep l = new LevelerMod().step();
        assertEquals("medium", l.value());
        l.set(" strong ");
        assertEquals("strong", l.value());
        assertEquals(2, l.picked());
        l.pick(0);
        assertEquals("light", l.value());
        l.set("loudest");
        assertEquals("medium", l.value());
        l.set(null);
        assertEquals("medium", l.value());
    }
}
