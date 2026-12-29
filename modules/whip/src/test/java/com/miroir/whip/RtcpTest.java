package com.miroir.whip;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class RtcpTest {
    private final List<Integer> lost = new ArrayList<>();
    private int keyframes;
    private final Rtcp.Feedback feedback = new Rtcp.Feedback() {
        @Override public void keyframe() { keyframes++; }
        @Override public void lost(int ssrc, int seq) { lost.add(seq); }
    };

    private static byte[] packet(int fmt, int type, int words) {
        byte[] p = new byte[(words + 1) * 4];
        p[0] = (byte) (0x80 | fmt);
        p[1] = (byte) type;
        p[3] = (byte) words;
        return p;
    }

    @Test public void pliAndFirAskForAKeyframe() {
        byte[] pli = packet(1, 206, 2), fir = packet(4, 206, 4);
        byte[] both = new byte[pli.length + fir.length];
        System.arraycopy(pli, 0, both, 0, pli.length);
        System.arraycopy(fir, 0, both, pli.length, fir.length);
        Rtcp.read(both, both.length, feedback);
        assertEquals(2, keyframes);
    }

    @Test public void nackListsEveryLostPacket() {
        byte[] nack = packet(1, 205, 3);
        Rtcp.putInt(nack, 8, 99);
        // 65535 lost, and the two after it (bits 0 and 1), across the wrap
        nack[12] = (byte) 0xff;
        nack[13] = (byte) 0xff;
        nack[15] = 3;
        Rtcp.read(nack, nack.length, feedback);
        assertEquals(Arrays.asList(65535, 0, 1), lost);
    }

    @Test public void aCutPacketIsLeftAlone() {
        byte[] nack = packet(1, 205, 3);
        Rtcp.read(nack, 10, feedback);
        assertEquals(0, lost.size());
    }

    @Test public void reportsCarryTheirCname() {
        byte[] sr = new byte[28];
        sr[0] = (byte) 0x80;
        sr[1] = (byte) 200;
        sr[3] = 6;
        byte[] p = WhipMedia.withCname(sr, 0x01020304);
        assertEquals(48, p.length);
        assertEquals(202, p[29] & 0xff);
        assertEquals(4, p[31]);
        assertEquals(0x01020304, Rtcp.getInt(p, 32));
        assertEquals(1, p[36]);
        assertEquals("miroir", new String(p, 38, p[37]));
    }
}
