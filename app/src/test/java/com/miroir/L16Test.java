package com.miroir;

import static org.junit.Assert.assertEquals;

/** The sound RTSP gets without Opus: 16-bit big-endian samples, made by the service. */
public class L16Test {
    @org.junit.Test
    public void pcmBecomesBigEndian() {
        byte[] le = {0x34, 0x12, (byte) 0xff, 0x7f};
        byte[] be = MiroirService.l16(le, 4, 16);
        assertEquals(0x12, be[0]);
        assertEquals(0x34, be[1]);
        assertEquals(0x7f, be[2]);
        byte[] eight = MiroirService.l16(new byte[]{(byte) 0x80, (byte) 0xff}, 2, 8);
        assertEquals(0, eight[0]);
        assertEquals(127, eight[2]);
    }
}
