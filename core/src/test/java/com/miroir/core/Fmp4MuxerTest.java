package com.miroir.core;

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

    @Test
    public void soundGoesAlongAsTrackTwo() {
        Fmp4Muxer.Sound opus = Fmp4Muxer.Sound.opus(2, 0);
        byte[] init = new Fmp4Muxer(SPS, PPS, 640, 480).initSegment(opus);
        assertEquals(List.of("ftyp", "moov"), boxes(init, 0, init.length));
        int moov = find(init, "moov");
        List<String> inMoov = boxes(init, moov + 8, moov + ByteBuffer.wrap(init).getInt(moov));
        assertEquals(List.of("mvhd", "trak", "trak", "mvex"), inMoov);
        assertTrue(find(init, "soun") > 0);
        assertTrue(find(init, "dOps") > find(init, "Opus"));
        // Two trex, for tracks 1 and 2
        int trex2 = find(init, "trex") + 32;
        assertEquals("trex", new String(init, trex2 + 4, 4, StandardCharsets.US_ASCII));
        assertEquals(2, ByteBuffer.wrap(init).getInt(trex2 + 12));
        assertEquals("opus", opus.codec);
    }

    @Test
    public void aacCarriesItsConfigInEsds() {
        byte[] config = {0x11, (byte) 0x90}; // AAC-LC, 48 kHz, stereo
        Fmp4Muxer.Sound aac = Fmp4Muxer.Sound.aac(config, 48_000, 2);
        byte[] init = new Fmp4Muxer(SPS, PPS, 640, 480).initSegment(aac);
        int esds = find(init, "esds");
        int size = ByteBuffer.wrap(init).getInt(esds);
        assertEquals(8 + 4 + 25 + config.length, size);
        assertEquals(0x11, init[esds + size - 5] & 0xff);
        assertEquals("mp4a.40.2", aac.codec);
    }

    @Test
    public void soundFragmentsPointAtTheirPackets() {
        Fmp4Muxer.Sound opus = Fmp4Muxer.Sound.opus(2, 0);
        List<byte[]> packets = List.of(new byte[]{1, 2, 3}, new byte[]{4, 5});
        byte[] f = opus.fragment(packets, new int[]{960, 960}, 2_000_000);
        assertEquals(List.of("moof", "mdat"), boxes(f, 0, f.length));
        ByteBuffer b = ByteBuffer.wrap(f);
        assertEquals(2, b.getInt(find(f, "tfhd") + 12));
        assertEquals(96_000, b.getLong(find(f, "tfdt") + 12)); // 2 s at 48 kHz
        int trun = find(f, "trun");
        assertEquals(2, b.getInt(trun + 12));
        int dataOffset = b.getInt(trun + 16);
        assertEquals(1, f[dataOffset]);
        assertEquals(4, f[dataOffset + 3]);
        assertEquals(960, b.getInt(trun + 20));
        assertEquals(3, b.getInt(trun + 24));
        assertEquals(2, b.getInt(trun + 32));
    }

    /** A new encoder after a turn: numbers go on, keyframes carry the new SPS and PPS as well. */
    @Test
    public void theNextMuxerGoesOnInTheSameStream() {
        Fmp4Muxer m = new Fmp4Muxer(SPS, PPS, 1280, 720);
        byte[] idr = {0, 0, 0, 1, 0x65, 0x11}, p = {0, 0, 0, 1, 0x41, 0x22};
        m.fragment(idr, 0, idr.length, 1_000_000, 33_333, true);
        m.fragment(p, 0, p.length, 1_033_333, 33_333, false);

        byte[] turned = {0x67, 0x42, (byte) 0xc0, 0x1f, 0x11};
        Fmp4Muxer n = m.next(turned, PPS, 720, 1280);
        byte[] init = n.initSegment();
        ByteBuffer ib = ByteBuffer.wrap(init);
        int avc1 = find(init, "stsd") + 16;
        assertEquals(720, ib.getShort(avc1 + 8 + 24));
        assertEquals(1280, ib.getShort(avc1 + 8 + 26));

        byte[] key = n.fragment(idr, 0, idr.length, 1_500_000, 33_333, true);
        ByteBuffer bb = ByteBuffer.wrap(key);
        assertEquals("fragment numbers go on", 3, bb.getInt(find(key, "mfhd") + 12));
        assertEquals("decode time from the same clock", 1_500_000L * 90 / 1000, bb.getLong(find(key, "tfdt") + 12));
        int mdat = find(key, "mdat") + 8;
        assertEquals(turned.length, bb.getInt(mdat));
        assertEquals(0x67, key[mdat + 4]);
        assertEquals(PPS.length, bb.getInt(mdat + 4 + turned.length));
        assertEquals(0x65, key[mdat + 8 + turned.length + PPS.length + 4]);
        byte[] inter = n.fragment(p, 0, p.length, 1_533_333, 33_333, false);
        assertEquals("only keyframes carry them", 8 + 4 + 2, inter.length - find(inter, "mdat"));
    }

    @Test
    public void avcCCarriesEveryPps() {
        byte[] pps2 = {0x68, (byte) 0xde, 0x3c, (byte) 0x80, 0x11};
        byte[] init = new Fmp4Muxer(CodecConfig.h264(SPS, List.of(PPS, pps2)), 1280, 720).initSegment();
        int avcC = find(init, "avcC");
        ByteBuffer bb = ByteBuffer.wrap(init);
        int at = avcC + 8 + 8 + SPS.length;
        assertEquals(2, init[at]);
        assertEquals(PPS.length, bb.getShort(at + 1));
        assertEquals(pps2.length, bb.getShort(at + 3 + PPS.length));
        assertEquals(bb.getInt(avcC), at + 5 + PPS.length + pps2.length - avcC);
    }
}
