package com.miroir;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class Fmp4MuxerTest {

    // Baseline profile, level 3.1 (42 c0 1f)
    private static final byte[] SPS = {0x67, 0x42, (byte) 0xc0, 0x1f, (byte) 0xda, 0x01, 0x40, 0x16};
    private static final byte[] PPS = {0x68, (byte) 0xce, 0x3c, (byte) 0x80};

    /** Top-level box types in order, failing if any size doesn't add up. */
    private static List<String> boxes(byte[] b, int from, int to) {
        List<String> types = new ArrayList<>();
        ByteBuffer bb = ByteBuffer.wrap(b);
        int at = from;
        while (at < to) {
            int size = bb.getInt(at);
            assertTrue("box size " + size + " at " + at, size >= 8 && at + size <= to);
            types.add(new String(b, at + 4, 4, StandardCharsets.US_ASCII));
            at += size;
        }
        assertEquals(to, at);
        return types;
    }

    private static int find(byte[] b, String type) {
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        outer:
        for (int i = 4; i + 4 <= b.length; i++) {
            for (int j = 0; j < 4; j++) if (b[i + j] != t[j]) continue outer;
            return i - 4;
        }
        throw new AssertionError(type + " not found");
    }

    @Test
    public void codecStringComesFromSps() {
        assertEquals("avc1.42c01f", new Fmp4Muxer(SPS, PPS, 1280, 720).codecString());
    }

    @Test
    public void initSegmentIsFtypThenMoov() {
        byte[] init = new Fmp4Muxer(SPS, PPS, 1280, 720).initSegment();
        assertEquals(List.of("ftyp", "moov"), boxes(init, 0, init.length));
        int moov = find(init, "moov");
        assertEquals(List.of("mvhd", "trak", "mvex"), boxes(init, moov + 8, moov + ByteBuffer.wrap(init).getInt(moov)));
        // avcC carries the parameter sets verbatim
        int avcC = find(init, "avcC");
        ByteBuffer bb = ByteBuffer.wrap(init);
        assertEquals(SPS.length, bb.getShort(avcC + 8 + 6));
        byte[] sps = new byte[SPS.length];
        System.arraycopy(init, avcC + 8 + 8, sps, 0, sps.length);
        assertArrayEquals(SPS, sps);
        // Width and height in the sample entry, which follows stsd's version and count
        // ("avc1" also appears earlier, as a brand in ftyp)
        int avc1 = find(init, "stsd") + 16;
        assertEquals("avc1", new String(init, avc1 + 4, 4, StandardCharsets.US_ASCII));
        assertEquals(1280, bb.getShort(avc1 + 8 + 24));
        assertEquals(720, bb.getShort(avc1 + 8 + 26));
    }

    @Test
    public void fragmentPointsAtItsSample() {
        Fmp4Muxer m = new Fmp4Muxer(SPS, PPS, 1280, 720);
        // Encoder output: an SPS (dropped), then an IDR slice, with mixed start code lengths
        byte[] annexB = {0, 0, 0, 1, 0x67, 0x42, 0, 0, 1, 0x65, 0x11, 0x22, 0x33};
        byte[] frag = m.fragment(annexB, 0, annexB.length, 2_000_000, 40_000, true);
        assertEquals(List.of("moof", "mdat"), boxes(frag, 0, frag.length));
        ByteBuffer bb = ByteBuffer.wrap(frag);

        int tfdt = find(frag, "tfdt");
        assertEquals(2L * Fmp4Muxer.TIMESCALE, bb.getLong(tfdt + 12));

        int trun = find(frag, "trun");
        int dataOffset = bb.getInt(trun + 16);
        int duration = bb.getInt(trun + 20);
        int size = bb.getInt(trun + 24);
        int flags = bb.getInt(trun + 28);
        assertEquals(3600, duration);
        assertEquals(0x02000000, flags);
        // data offset is from the start of moof (offset 0) to the first sample byte
        int mdat = find(frag, "mdat");
        assertEquals(mdat + 8, dataOffset);
        assertEquals(frag.length - dataOffset, size);
        assertArrayEquals(new byte[]{0, 0, 0, 4, 0x65, 0x11, 0x22, 0x33},
            java.util.Arrays.copyOfRange(frag, dataOffset, frag.length));
    }

    @Test
    public void sequenceNumbersIncrease() {
        Fmp4Muxer m = new Fmp4Muxer(SPS, PPS, 640, 480);
        byte[] nal = {0, 0, 1, 0x41, 0x01};
        byte[] a = m.fragment(nal, 0, nal.length, 0, 40_000, false);
        byte[] b = m.fragment(nal, 0, nal.length, 40_000, 40_000, false);
        assertEquals(1, ByteBuffer.wrap(a).getInt(find(a, "mfhd") + 12));
        assertEquals(2, ByteBuffer.wrap(b).getInt(find(b, "mfhd") + 12));
        assertEquals(0x01010000, ByteBuffer.wrap(a).getInt(find(a, "trun") + 28));
    }
}
