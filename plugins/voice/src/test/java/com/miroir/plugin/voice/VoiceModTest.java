package com.miroir.plugin.voice;

import android.content.Context;
import android.media.AudioFormat;

import com.miroir.core.AudioStep;
import com.miroir.core.PluginContext;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class VoiceModTest {
    private static final int RATE = 48000;

    private static final PluginContext CONTEXT = new PluginContext() {
        @Override public String pluginId() { return "com.miroir.plugin.voice"; }
        @Override public Context context() { return RuntimeEnvironment.getApplication(); }
        @Override public String text(String name, Object... args) { return name; }
    };

    /** A second of a tone in 16-bit stereo, both channels the same */
    private static byte[] tone(double hz) {
        byte[] b = new byte[RATE * 4];
        for (int i = 0; i < RATE; i++) {
            short s = (short) Math.round(Math.sin(2 * Math.PI * hz * i / RATE) * 12000);
            for (int ch = 0; ch < 2; ch++) {
                b[i * 4 + ch * 2] = (byte) s;
                b[i * 4 + ch * 2 + 1] = (byte) (s >> 8);
            }
        }
        return b;
    }

    /** The loudest frequency of one channel, from a tenth of a second on, by Goertzel, to 1 Hz */
    private static double loudest(byte[] b, int channel) {
        int from = RATE / 10, n = RATE - from;
        double[] x = new double[n];
        for (int i = 0; i < n; i++) {
            int at = (from + i) * 4 + channel * 2;
            x[i] = (short) ((b[at] & 0xff) | (b[at + 1] << 8)) / 32768.0;
        }
        double best = 0, bestHz = 0;
        for (int hz = 50; hz <= 3000; hz++) {
            double k = 2 * Math.cos(2 * Math.PI * hz / RATE), s1 = 0, s2 = 0;
            for (double v : x) {
                double s0 = v + k * s1 - s2;
                s2 = s1;
                s1 = s0;
            }
            double power = s1 * s1 + s2 * s2 - k * s1 * s2;
            if (power > best) {
                best = power;
                bestHz = hz;
            }
        }
        return bestHz;
    }

    private static byte[] shifted(double hz, int semitones) {
        AudioStep v = new VoiceMod(CONTEXT).step();
        v.set(String.valueOf(semitones));
        byte[] b = tone(hz);
        // In blocks of 20 ms, as the sound thread hands them
        int block = RATE / 50 * 4;
        for (int at = 0; at < b.length; at += block) {
            byte[] part = java.util.Arrays.copyOfRange(b, at, at + block);
            v.process(part, part.length, AudioFormat.ENCODING_PCM_16BIT, RATE, 2);
            System.arraycopy(part, 0, b, at, block);
        }
        return b;
    }

    @Test
    public void anOctaveUpDoublesTheTone() {
        byte[] b = shifted(440, 12);
        assertEquals(880, loudest(b, 0), 880 * .01);
        assertEquals(880, loudest(b, 1), 880 * .01);
    }

    @Test
    public void anOctaveDownHalvesIt() {
        assertEquals(220, loudest(shifted(440, -12), 0), 220 * .01);
    }

    @Test
    public void fiveSemitonesMoveItByTheirRatio() {
        double want = 440 * Math.pow(2, 5 / 12.0);
        assertEquals(want, loudest(shifted(440, 5), 0), want * .01);
        want = 440 * Math.pow(2, -3 / 12.0);
        assertEquals(want, loudest(shifted(440, -3), 0), want * .01);
    }

    @Test
    public void theLengthStaysAndZeroChangesNothing() {
        byte[] b = tone(440), copy = b.clone();
        AudioStep v = new VoiceMod(CONTEXT).step();
        v.set("0");
        v.process(b, b.length, AudioFormat.ENCODING_PCM_16BIT, RATE, 2);
        assertArrayEquals(copy, b);
        assertEquals(RATE * 4, shifted(440, 7).length);
    }

    @Test
    public void keepsItsSettingInBounds() {
        AudioStep v = new VoiceMod(CONTEXT).step();
        v.set("30");
        assertEquals("12", v.value());
        v.set("nope");
        assertEquals("4", v.value());
        v.levels(new int[]{-5});
        assertEquals("-5", v.value());
    }
}
