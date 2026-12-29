package com.miroir.plugin.srt;

import org.junit.Test;

import java.io.ByteArrayOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TsTest {
    private static final byte[] SPS = {0x67, 0x42, (byte) 0xC0, 0x1F}, PPS = {0x68, (byte) 0xCE, 0x3C, (byte) 0x80};

    private static int pid(byte[] b, int at) { return ((b[at + 1] & 0x1F) << 8) | (b[at + 2] & 0xFF); }

    @Test
    public void packetsAre188BytesWithCountersPerPid() {
        Ts ts = new Ts();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] frame = new byte[5000];
        frame[3] = 1;
        frame[4] = 0x65;
        ts.video(frame, frame.length, 90_000, true, SPS, PPS, out);
        ts.video(frame, 300, 93_000, false, SPS, PPS, out);
        byte[] b = out.toByteArray();
        assertEquals(0, b.length % 188);
        int[] last = new int[0x2000];
        java.util.Arrays.fill(last, -1);
        for (int at = 0; at < b.length; at += 188) {
            assertEquals(0x47, b[at] & 0xFF);
            int pid = pid(b, at), cc = b[at + 3] & 15;
            if (last[pid] >= 0) assertEquals((last[pid] + 1) & 15, cc);
            last[pid] = cc;
        }
        // The tables first, then the frame with its clock
        assertEquals(0, pid(b, 0));
        assertEquals(Ts.PMT_PID, pid(b, 188));
        assertEquals(Ts.VIDEO_PID, pid(b, 376));
        assertTrue((b[376 + 5] & 0x50) == 0x50);
    }

    @Test
    public void theTablesCarryAValidCrc() {
        Ts ts = new Ts();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ts.sound(true);
        ts.audio(new byte[100], 90_000, new byte[]{0x12, 0x10}, 2, out);
        byte[] b = out.toByteArray();
        for (int at : new int[]{0, 188}) {
            int length = ((b[at + 6] & 0x0F) << 8) | (b[at + 7] & 0xFF);
            byte[] section = java.util.Arrays.copyOfRange(b, at + 5, at + 8 + length);
            // The CRC over a section with its CRC is 0
            assertEquals(0, Ts.crc32(section, section.length));
        }
        // Two streams in the PMT
        int pmtLength = ((b[188 + 6] & 0x0F) << 8) | (b[188 + 7] & 0xFF);
        assertEquals(13 + 10, pmtLength);
    }

    @Test
    public void thePtsReadsBack() {
        Ts ts = new Ts();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long pts = 0x1_2345_6789L;
        ts.audio(new byte[10], pts, new byte[]{0x12, 0x10}, 2, out);
        byte[] b = out.toByteArray();
        int at = 376;
        // Past the adaptation field, if any
        int payload = at + 4 + (((b[at + 3] & 0x20) != 0) ? 1 + (b[at + 4] & 0xFF) : 0);
        assertEquals(0xC0, b[payload + 3] & 0xFF);
        int p = payload + 9;
        long read = ((long) (b[p] & 0x0E) << 29) | ((b[p + 1] & 0xFF) << 22) | ((b[p + 2] & 0xFE) << 14)
            | ((b[p + 3] & 0xFF) << 7) | ((b[p + 4] & 0xFE) >> 1);
        assertEquals(pts, read);
        // The PES length covers the header's rest, the ADTS header and the frame
        assertEquals(8 + 7 + 10, ((b[payload + 4] & 0xFF) << 8) | (b[payload + 5] & 0xFF));
    }

    @Test
    public void adtsSaysWhatTheConfigSays() {
        byte[] h = new byte[7];
        // AAC LC, 44.1 kHz, stereo
        Ts.adts(h, 100, new byte[]{0x12, 0x10}, 2);
        assertEquals(0xFF, h[0] & 0xFF);
        assertEquals(0xF1, h[1] & 0xFF);
        assertEquals(1, (h[2] & 0xFF) >> 6);
        assertEquals(4, (h[2] >> 2) & 15);
        assertEquals(2, ((h[2] & 1) << 2) | ((h[3] & 0xFF) >> 6));
        assertEquals(107, ((h[3] & 3) << 11) | ((h[4] & 0xFF) << 3) | ((h[5] & 0xFF) >> 5));
    }
}
