package com.miroir.mono;

import android.media.AudioFormat;

import com.miroir.core.AudioStep;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class MonoModTest {
    private static byte[] pcm16(int... s) {
        byte[] b = new byte[s.length * 2];
        for (int i = 0; i < s.length; i++) { b[i * 2] = (byte) s[i]; b[i * 2 + 1] = (byte) (s[i] >> 8); }
        return b;
    }

    private static byte[] mixed(int channels, int... s) {
        AudioStep m = new MonoMod().step();
        byte[] p = pcm16(s);
        m.process(p, p.length, AudioFormat.ENCODING_PCM_16BIT, 48000, channels);
        return p;
    }

    @Test
    public void bothChannelsGetTheAverage() {
        assertArrayEquals(pcm16(1500, 1500, 0, 0), mixed(2, 1000, 2000, 3000, -3000));
    }

    @Test
    public void loudChannelsDoNotClip() {
        assertArrayEquals(pcm16(32767, 32767, -32768, -32768), mixed(2, 32767, 32767, -32768, -32768));
        assertArrayEquals(pcm16(0, 0, 2, 2), mixed(2, 32767, -32768, 1, 2));
    }

    @Test
    public void anyChannelCountAndMonoAsItIs() {
        assertArrayEquals(pcm16(200, 200, 200), mixed(3, 100, 200, 300));
        assertArrayEquals(pcm16(5, -7), mixed(1, 5, -7));
    }

    @Test
    public void floatToo() {
        ByteBuffer b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(1f).putFloat(0.5f);
        new MonoMod().step().process(b.array(), 8, AudioFormat.ENCODING_PCM_FLOAT, 48000, 2);
        assertEquals(0.75f, b.getFloat(0), 0f);
        assertEquals(0.75f, b.getFloat(4), 0f);
    }
}
