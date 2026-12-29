package com.miroir.volume;

import android.media.AudioFormat;

import com.miroir.core.AudioStep;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VolumeModTest {
    private static byte[] pcm16(int... s) {
        byte[] b = new byte[s.length * 2];
        for (int i = 0; i < s.length; i++) { b[i * 2] = (byte) s[i]; b[i * 2 + 1] = (byte) (s[i] >> 8); }
        return b;
    }

    @Test
    public void halfIsHalfAndZeroIsSilence() {
        AudioStep v = new VolumeMod().step();
        v.set("50");
        byte[] b = pcm16(1000, -2000);
        v.process(b, b.length, AudioFormat.ENCODING_PCM_16BIT, 48000, 2);
        assertArrayEquals(pcm16(500, -1000), b);
        assertFalse(v.silences());
        v.set("0");
        v.process(b, b.length, AudioFormat.ENCODING_PCM_16BIT, 48000, 2);
        assertArrayEquals(pcm16(0, 0), b);
        assertTrue(v.silences());
    }

    @Test
    public void loudPeaksClipAndOddValuesRound() {
        AudioStep v = new VolumeMod().step();
        v.set("200");
        byte[] b = pcm16(30000);
        v.process(b, b.length, AudioFormat.ENCODING_PCM_16BIT, 48000, 1);
        assertArrayEquals(pcm16(Short.MAX_VALUE), b);
        v.set("73");
        assertEquals("75", v.value());
        v.set("loud");
        assertEquals("100", v.value());
    }
}
