package com.miroir.rtp;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RtpPacketizerTest {

    private final List<byte[]> sent = new ArrayList<>();
    private final com.miroir.core.Rtp.Out out = (data, length) -> sent.add(Arrays.copyOf(data, length));

    private static byte[] annexB(byte[]... nals) { return com.miroir.core.RawRecord.withStartCodes(nals); }

    private static int seq(byte[] p) { return ((p[2] & 0xff) << 8) | (p[3] & 0xff); }
    private static long ts(byte[] p) { return ((p[4] & 0xffL) << 24) | ((p[5] & 0xff) << 16) | ((p[6] & 0xff) << 8) | (p[7] & 0xff); }
    private static boolean marker(byte[] p) { return (p[1] & 0x80) != 0; }

    @Test
    public void smallNalsGoOneEachWithTheMarkerOnTheLast() throws Exception {
        RtpPacketizer p = new RtpPacketizer(96, 90_000, 0x11223344, 7);
        byte[] sps = {0x67, 0x42, (byte) 0xc0, 0x1f}, pps = {0x68, (byte) 0xce, 0x3c, (byte) 0x80}, idr = {0x65, 1, 2, 3};
        byte[] frame = annexB(sps, pps, idr);
        p.h264(frame, 0, frame.length, 1234, out);
        assertEquals(3, sent.size());
        for (int i = 0; i < 3; i++) {
            byte[] pk = sent.get(i);
            assertEquals(0x80, pk[0] & 0xff);
            assertEquals(96, pk[1] & 0x7f);
            assertEquals(7 + i, seq(pk));
            assertEquals(1234, ts(pk));
            assertEquals(i == 2, marker(pk));
        }
        assertEquals(0x67, sent.get(0)[12]);
        assertEquals(0x65, sent.get(2)[12]);
    }

    @Test
    public void bigNalsSplitIntoFuA() throws Exception {
        RtpPacketizer p = new RtpPacketizer(96, 90_000, 1, 0);
        byte[] nal = new byte[3000];
        nal[0] = 0x65;
        for (int i = 1; i < nal.length; i++) nal[i] = (byte) i;
        byte[] frame = annexB(nal);
        p.h264(frame, 0, frame.length, 0, out);
        assertEquals(3, sent.size());
        java.io.ByteArrayOutputStream joined = new java.io.ByteArrayOutputStream();
        joined.write(0x65);
        for (int i = 0; i < sent.size(); i++) {
            byte[] pk = sent.get(i);
            assertTrue(pk.length <= 12 + RtpPacketizer.MAX_PAYLOAD);
            assertEquals("FU-A with the IDR's NRI", 0x60 | 28, pk[12] & 0xff);
            assertEquals("start bit", i == 0, (pk[13] & 0x80) != 0);
            assertEquals("end bit", i == 2, (pk[13] & 0x40) != 0);
            assertEquals(5, pk[13] & 0x1f);
            assertEquals(i == 2, marker(pk));
            joined.write(pk, 14, pk.length - 14);
        }
        assertTrue(Arrays.equals(nal, joined.toByteArray()));
    }

    @Test
    public void sequenceWrapsAround() throws Exception {
        RtpPacketizer p = new RtpPacketizer(97, 48_000, 1, 0xffff);
        p.audio(new byte[]{1, 2}, 0, 2, 0, 0, out);
        p.audio(new byte[]{1, 2}, 0, 2, 960, 0, out);
        assertEquals(0xffff, seq(sent.get(0)));
        assertEquals(0, seq(sent.get(1)));
        assertEquals(960, ts(sent.get(1)));
    }

    @Test
    public void longPcmIsSplitOnWholeSamplesWithMovingTimestamps() throws Exception {
        RtpPacketizer p = new RtpPacketizer(97, 44_100, 1, 0);
        p.audio(new byte[3000], 0, 3000, 100, 4, out);
        assertEquals(3, sent.size());
        assertEquals(12 + 1400, sent.get(0).length);
        assertEquals(100, ts(sent.get(0)));
        assertEquals(100 + 350, ts(sent.get(1)));
        assertEquals(100 + 700, ts(sent.get(2)));
        assertEquals(12 + 200, sent.get(2).length);
    }

    @Test
    public void senderReportOnlyAfterAPacket() throws Exception {
        RtpPacketizer p = new RtpPacketizer(96, 90_000, 0x01020304, 0);
        assertNull(p.senderReport(1000));
        p.audio(new byte[10], 0, 10, 5000, 0, out);
        byte[] sr = p.senderReport(System.currentTimeMillis());
        assertEquals(28, sr.length);
        assertEquals(200, sr[1] & 0xff);
        assertEquals(0x01020304, java.nio.ByteBuffer.wrap(sr, 4, 4).getInt());
        assertEquals("one packet", 1, java.nio.ByteBuffer.wrap(sr, 20, 4).getInt());
        assertEquals("ten payload bytes", 10, java.nio.ByteBuffer.wrap(sr, 24, 4).getInt());
    }

    /** RFC 7798: a 2-byte payload header of type 49, then S/E and the real type; the pieces join back. */
    @Test
    public void bigH265UnitsSplitIntoFragmentationUnits() throws Exception {
        RtpPacketizer p = new RtpPacketizer(96, 90_000, 1, 0);
        byte[] vps = {0x40, 0x01, 0x0c}, nal = new byte[3000];
        nal[0] = 0x26;  // IDR_W_RADL
        nal[1] = 0x01;
        for (int i = 2; i < nal.length; i++) nal[i] = (byte) i;
        byte[] frame = annexB(vps, nal);
        p.h265(frame, 0, frame.length, 0, out);
        assertEquals(4, sent.size());
        assertEquals("a small unit goes whole", 0x40, sent.get(0)[12] & 0xff);
        assertTrue(!marker(sent.get(0)));
        java.io.ByteArrayOutputStream joined = new java.io.ByteArrayOutputStream();
        joined.write(0x26);
        joined.write(0x01);
        for (int i = 1; i < 4; i++) {
            byte[] pk = sent.get(i);
            assertTrue(pk.length <= 12 + RtpPacketizer.MAX_PAYLOAD);
            assertEquals("type 49", 49, (pk[12] >> 1) & 0x3f);
            assertEquals("layer and TID kept", 0x01, pk[13]);
            assertEquals("start bit", i == 1, (pk[14] & 0x80) != 0);
            assertEquals("end bit", i == 3, (pk[14] & 0x40) != 0);
            assertEquals(19, pk[14] & 0x3f);
            assertEquals("the marker on the frame's last packet", i == 3, marker(pk));
            joined.write(pk, 15, pk.length - 15);
        }
        assertArrayEquals(nal, joined.toByteArray());
    }
}
