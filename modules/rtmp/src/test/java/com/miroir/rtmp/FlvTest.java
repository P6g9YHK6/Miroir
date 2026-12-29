package com.miroir.rtmp;

import com.miroir.core.Nals;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;

public class FlvTest {
    private static final byte[] SPS = {0x67, 0x42, (byte) 0xc0, 0x1f, 1}, PPS = {0x68, (byte) 0xce, 0x3c};

    @Test
    public void avcSequenceHeader() {
        assertArrayEquals(new byte[]{0x17, 0, 0, 0, 0, 1, 0x42, (byte) 0xc0, 0x1f, (byte) 0xff, (byte) 0xe1, 0, 5,
            0x67, 0x42, (byte) 0xc0, 0x1f, 1, 1, 0, 3, 0x68, (byte) 0xce, 0x3c}, Flv.avcConfig(SPS, PPS));
    }

    @Test
    public void framesAsAvccWithoutParameterSets() {
        // AUD, SPS, PPS, then two slices; 3 and 4-byte start codes
        byte[] annexB = {0, 0, 0, 1, 9, (byte) 0xf0, 0, 0, 0, 1, 0x67, 0x42, 0, 0, 1, 0x68, (byte) 0xce,
            0, 0, 0, 1, 0x65, 1, 2, 3, 0, 0, 1, 0x65, 4};
        byte[] f = Flv.avcFrame(annexB, annexB.length, true, new Nals());
        assertArrayEquals(new byte[]{0x17, 1, 0, 0, 0, 0, 0, 0, 4, 0x65, 1, 2, 3, 0, 0, 0, 2, 0x65, 4}, f);
        byte[] p = {0, 0, 1, 0x41, 7};
        assertArrayEquals(new byte[]{0x27, 1, 0, 0, 0, 0, 0, 0, 2, 0x41, 7}, Flv.avcFrame(p, p.length, false, new Nals()));
        byte[] only = {0, 0, 1, 9, (byte) 0xf0};
        assertNull(Flv.avcFrame(only, only.length, false, new Nals()));
    }

    @Test
    public void aacTags() {
        assertArrayEquals(new byte[]{(byte) 0xaf, 0, 0x12, 0x10}, Flv.aacConfig(new byte[]{0x12, 0x10}, 2));
        assertArrayEquals(new byte[]{(byte) 0xae, 1, 5, 6}, Flv.aacFrame(new byte[]{5, 6}, 1));
    }
}
