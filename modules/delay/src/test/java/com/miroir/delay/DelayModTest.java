package com.miroir.delay;

import android.media.AudioFormat;

import com.miroir.core.AudioStep;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DelayModTest {
    private static final int RATE = 8000, CH = 2, PCM16 = AudioFormat.ENCODING_PCM_16BIT;

    /** Frame i holds i on the left and -i on the right. */
    private static short[] ramp(int frames) {
        short[] s = new short[frames * CH];
        for (int i = 0; i < frames; i++) { s[i * 2] = (short) (i + 1); s[i * 2 + 1] = (short) -(i + 1); }
        return s;
    }

    private static short[] run(AudioStep d, short[] in, int block) {
        short[] out = new short[in.length];
        byte[] b = new byte[block * CH * 2];
        for (int f = 0; f < in.length; f += block * CH) {
            int n = Math.min(block * CH, in.length - f);
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(in, f, n);
            d.process(b, n * 2, PCM16, RATE, CH);
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out, f, n);
        }
        return out;
    }

    @Test
    public void holdsTheSoundBackExactlyAcrossBlocks() {
        AudioStep d = new DelayMod().step();
        d.set("50");
        // 50 ms at 8 kHz is 400 frames, over blocks of 333 that don't line up with it
        short[] in = ramp(3000), out = run(d, in, 333);
        for (int i = 0; i < 400 * CH; i++) assertEquals(0, out[i]);
        for (int i = 400 * CH; i < out.length; i++) assertEquals(in[i - 400 * CH], out[i]);
    }

    @Test
    public void zeroLeavesItAlone() {
        AudioStep d = new DelayMod().step();
        d.set("0");
        short[] in = ramp(1000);
        org.junit.Assert.assertArrayEquals(in, run(d, in, 256));
    }

    @Test
    public void floatIsDelayedToo() {
        AudioStep d = new DelayMod().step();
        d.set("10");
        int frames = 400, lag = 80;
        ByteBuffer b = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) b.putFloat(i * 4, i / 1000f);
        byte[] pcm = b.array();
        d.process(pcm, pcm.length, AudioFormat.ENCODING_PCM_FLOAT, RATE, 1);
        for (int i = 0; i < frames; i++) assertEquals(i < lag ? 0f : (i - lag) / 1000f, b.getFloat(i * 4), 0f);
    }

    @Test
    public void aChangeFadesWithoutAJump() {
        AudioStep d = new DelayMod().step();
        d.set("100");
        // A steady tone, then the delay moves: no step between samples bigger than the tone's own
        int frames = RATE * 2;
        short[] in = new short[frames * CH];
        for (int i = 0; i < frames; i++) in[i * 2] = in[i * 2 + 1] = (short) (10000 * Math.sin(2 * Math.PI * 200 * i / RATE));
        short[] a = run(d, java.util.Arrays.copyOfRange(in, 0, RATE * CH), 160);
        d.set("370");
        short[] b = run(d, java.util.Arrays.copyOfRange(in, RATE * CH, in.length), 160);
        int most = 0;
        // Past the first delay's silence, the tone changes at most 10000 * 2 pi * 200 / 8000 a sample
        short[] all = new short[in.length];
        System.arraycopy(a, 0, all, 0, a.length);
        System.arraycopy(b, 0, all, a.length, b.length);
        for (int i = 900 * CH; i + CH < all.length; i += CH) most = Math.max(most, Math.abs(all[i + CH] - all[i]));
        assertTrue("jump of " + most, most < 1800);
        // Once faded, the new delay is exact
        int lag = 370 * RATE / 1000;
        for (int i = (RATE + lag + 200) * CH; i < all.length; i++) assertEquals(in[i - lag * CH], all[i]);
    }

    @Test
    public void aNewFormatStartsClean() {
        AudioStep d = new DelayMod().step();
        d.set("20");
        run(d, ramp(500), 100);
        // Mono at 16 kHz: 320 frames of silence, none of the old sound
        byte[] b = new byte[1000 * 2];
        java.util.Arrays.fill(b, (byte) 1);
        d.process(b, b.length, PCM16, 16000, 1);
        for (int i = 0; i < 320 * 2; i++) assertEquals(0, b[i]);
        assertEquals(1, b[320 * 2]);
    }

    @Test
    public void keepsItsSettingAsOneLine() {
        AudioStep d = new DelayMod().step();
        assertEquals("200", d.value());
        d.set("456");
        assertEquals("460", d.value());
        d.set("5000");
        assertEquals("1000", d.value());
        d.set("-3");
        assertEquals("0", d.value());
        d.set("late");
        assertEquals("200", d.value());
    }
}
