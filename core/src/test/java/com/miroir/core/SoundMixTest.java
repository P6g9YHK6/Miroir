package com.miroir.core;

import android.media.AudioFormat;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.Assert.assertEquals;

public class SoundMixTest {

    private static byte[] pcm16(int... s) {
        ByteBuffer b = ByteBuffer.allocate(s.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int v : s) b.putShort((short) v);
        return b.array();
    }

    private static int at(byte[] b, int i) { return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getShort(i * 2); }

    @Test public void sixteenBitAddsAndClips() {
        byte[] a = pcm16(1000, -1000, 30000, -30000, 0), b = pcm16(234, -234, 10000, -10000, -5);
        SoundMix.add(a, b, a.length, AudioFormat.ENCODING_PCM_16BIT);
        assertEquals(1234, at(a, 0));
        assertEquals(-1234, at(a, 1));
        assertEquals(Short.MAX_VALUE, at(a, 2));
        assertEquals(Short.MIN_VALUE, at(a, 3));
        assertEquals(-5, at(a, 4));
    }

    @Test public void onlyTheBytesReadAreMixed() {
        byte[] a = pcm16(1, 1), b = pcm16(1, 1);
        SoundMix.add(a, b, 2, AudioFormat.ENCODING_PCM_16BIT);
        assertEquals(2, at(a, 0));
        assertEquals(1, at(a, 1));
    }

    @Test public void eightBitIsCenteredOn128() {
        byte[] a = {(byte) 128, (byte) 200, (byte) 250}, b = {(byte) 128, (byte) 100, (byte) 250};
        SoundMix.add(a, b, 3, AudioFormat.ENCODING_PCM_8BIT);
        assertEquals(128, a[0] & 0xff);
        assertEquals(172, a[1] & 0xff);
        assertEquals(255, a[2] & 0xff);
    }

    @Test public void floatClipsAtOne() {
        ByteBuffer x = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.25f).putFloat(0.75f);
        ByteBuffer y = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.5f).putFloat(0.5f);
        byte[] a = x.array();
        SoundMix.add(a, y.array(), 8, AudioFormat.ENCODING_PCM_FLOAT);
        ByteBuffer r = ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(0.75f, r.getFloat(0), 0);
        assertEquals(1f, r.getFloat(4), 0);
    }
}
