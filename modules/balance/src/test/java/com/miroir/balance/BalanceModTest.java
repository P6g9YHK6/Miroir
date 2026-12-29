package com.miroir.balance;

import android.media.AudioFormat;

import com.miroir.core.AudioStep;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class BalanceModTest {
    private static byte[] pcm16(int... s) {
        byte[] b = new byte[s.length * 2];
        for (int i = 0; i < s.length; i++) { b[i * 2] = (byte) s[i]; b[i * 2 + 1] = (byte) (s[i] >> 8); }
        return b;
    }

    private static byte[] balanced(String set, int channels, int... s) {
        AudioStep b = new BalanceMod().step();
        b.set(set);
        byte[] p = pcm16(s);
        b.process(p, p.length, AudioFormat.ENCODING_PCM_16BIT, 48000, channels);
        return p;
    }

    @Test
    public void fullLeftSilencesTheRightAndKeepsTheLeft() {
        assertArrayEquals(pcm16(1000, 0, -32768, 0), balanced("-100", 2, 1000, 2000, -32768, 32767));
        assertArrayEquals(pcm16(0, 2000), balanced("100", 2, 1000, 2000));
    }

    @Test
    public void halfWayLowersTheFarSideByHalf() {
        assertArrayEquals(pcm16(500, 2000), balanced("50", 2, 1000, 2000));
        assertArrayEquals(pcm16(1000, 1500), balanced("-25", 2, 1000, 2000));
        assertArrayEquals(pcm16(1000, 2000), balanced("0", 2, 1000, 2000));
    }

    @Test
    public void monoAndTheCentreAreLeftAlone() {
        assertArrayEquals(pcm16(1000, 2000), balanced("-100", 1, 1000, 2000));
        // 5.1: front left, front right, centre, bass, back left, back right
        assertArrayEquals(pcm16(1000, 0, 3000, 4000, 5000, 6000), balanced("-100", 6, 1000, 2000, 3000, 4000, 5000, 6000));
    }

    @Test
    public void floatToo() {
        ByteBuffer b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.5f).putFloat(-0.5f);
        AudioStep s = new BalanceMod().step();
        s.set("60");
        s.process(b.array(), 8, AudioFormat.ENCODING_PCM_FLOAT, 48000, 2);
        assertEquals(0.2f, b.getFloat(0), 1e-6f);
        assertEquals(-0.5f, b.getFloat(4), 0f);
    }

    @Test
    public void keepsItsSettingAsOneLine() {
        AudioStep b = new BalanceMod().step();
        assertEquals("0", b.value());
        b.set("-33");
        assertEquals("-35", b.value());
        assertEquals("L 35", b.levelText(-35));
        b.set("300");
        assertEquals("100", b.value());
        b.set("right");
        assertEquals("0", b.value());
    }
}
