package com.miroir;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Fragmented MP4 (ISO BMFF) for one live H.264 track, as a browser's MediaSource expects it:
 * an init segment (ftyp + moov), then one moof + mdat fragment per frame.
 */
final class Fmp4Muxer {

    static final int TIMESCALE = 90_000;

    private final byte[] sps, pps;
    private final int width, height;
    private int sequence;

    /** {@code sps} and {@code pps} are single NAL units, without start codes. */
    Fmp4Muxer(byte[] sps, byte[] pps, int width, int height) {
        this.sps = sps;
        this.pps = pps;
        this.width = width;
        this.height = height;
    }

    /** RFC 6381 codec string for MediaSource.isTypeSupported / addSourceBuffer, e.g. avc1.42c01f. */
    String codecString() {
        return String.format(Locale.ROOT, "avc1.%02x%02x%02x", sps[1] & 0xff, sps[2] & 0xff, sps[3] & 0xff);
    }

    byte[] initSegment() {
        Box ftyp = new Box("ftyp").ascii("iso5").u32(512).ascii("iso5").ascii("iso6").ascii("avc1").ascii("mp41");

        Box mvhd = new Box("mvhd").u32(0).u32(0).u32(0).u32(1000).u32(0)
            .u32(0x00010000).u16(0x0100).zeros(10).matrix().zeros(24).u32(2);

        Box tkhd = new Box("tkhd").u32(3).u32(0).u32(0).u32(1).u32(0).u32(0).zeros(8)
            .u16(0).u16(0).u16(0).u16(0).matrix().u32(width << 16).u32(height << 16);

        Box mdhd = new Box("mdhd").u32(0).u32(0).u32(0).u32(TIMESCALE).u32(0).u16(0x55c4).u16(0);
        Box hdlr = new Box("hdlr").u32(0).u32(0).ascii("vide").zeros(12).bytes("Miroir\0".getBytes(StandardCharsets.US_ASCII));
        Box vmhd = new Box("vmhd").u32(1).zeros(8);
        Box dinf = new Box("dinf").child(new Box("dref").u32(0).u32(1).child(new Box("url ").u32(1)));

        Box avcC = new Box("avcC").u8(1).u8(sps[1] & 0xff).u8(sps[2] & 0xff).u8(sps[3] & 0xff)
            .u8(0xff)                       // 4-byte NAL lengths
            .u8(0xe1).u16(sps.length).bytes(sps)
            .u8(1).u16(pps.length).bytes(pps);
        Box avc1 = new Box("avc1").zeros(6).u16(1)   // data_reference_index
            .zeros(16).u16(width).u16(height)
            .u32(0x00480000).u32(0x00480000).u32(0).u16(1)
            .zeros(32).u16(0x0018).u16(0xffff)
            .child(avcC);
        Box stbl = new Box("stbl")
            .child(new Box("stsd").u32(0).u32(1).child(avc1))
            .child(new Box("stts").u32(0).u32(0))
            .child(new Box("stsc").u32(0).u32(0))
            .child(new Box("stsz").u32(0).u32(0).u32(0))
            .child(new Box("stco").u32(0).u32(0));
        Box minf = new Box("minf").child(vmhd).child(dinf).child(stbl);
        Box trak = new Box("trak").child(tkhd).child(new Box("mdia").child(mdhd).child(hdlr).child(minf));
        Box mvex = new Box("mvex").child(new Box("trex").u32(0).u32(1).u32(1).u32(0).u32(0).u32(0));
        Box moov = new Box("moov").child(mvhd).child(trak).child(mvex);

        ByteArrayOutputStream o = new ByteArrayOutputStream(1024);
        ftyp.writeTo(o);
        moov.writeTo(o);
        return o.toByteArray();
    }

    /**
     * One frame as moof + mdat. {@code annexB} is the encoder output (start-code delimited);
     * {@code ptsUs} is its timestamp and {@code durationUs} the expected time to the next frame.
     */
    byte[] fragment(byte[] annexB, int offset, int length, long ptsUs, long durationUs, boolean key) {
        byte[] sample = toLengthPrefixed(annexB, offset, length);
        long baseTime = ptsUs * TIMESCALE / 1_000_000;
        int duration = (int) Math.max(1, durationUs * TIMESCALE / 1_000_000);
        // Sample flags: keyframes depend on nothing; others depend on earlier frames
        int flags = key ? 0x02000000 : 0x01010000;

        // trun's data offset counts from the start of moof to the sample bytes in mdat;
        // moof is built once with a placeholder to learn its size
        Box trun = trun(0, duration, sample.length, flags);
        Box moof = moof(baseTime, trun);
        int dataOffset = moof.size() + 8;
        moof = moof(baseTime, trun(dataOffset, duration, sample.length, flags));
        sequence++;

        ByteArrayOutputStream o = new ByteArrayOutputStream(moof.size() + sample.length + 8);
        moof.writeTo(o);
        new Box("mdat").bytes(sample).writeTo(o);
        return o.toByteArray();
    }

    private Box moof(long baseTime, Box trun) {
        Box mfhd = new Box("mfhd").u32(0).u32(sequence + 1);
        Box tfhd = new Box("tfhd").u32(0x020000).u32(1);  // default-base-is-moof, track 1
        Box tfdt = new Box("tfdt").u32(0x01000000).u64(baseTime); // version 1: 64-bit time
        return new Box("moof").child(mfhd).child(new Box("traf").child(tfhd).child(tfdt).child(trun));
    }

    private static Box trun(int dataOffset, int duration, int size, int flags) {
        // data-offset, sample-duration, sample-size and sample-flags present
        return new Box("trun").u32(0x000701).u32(1).u32(dataOffset).u32(duration).u32(size).u32(flags);
    }

    // ---- H.264 bitstream -------------------------------------------------------------------

    /** Splits Annex-B data on 00 00 01 / 00 00 00 01 start codes. */
    static List<byte[]> nalUnits(byte[] b, int offset, int length) {
        List<byte[]> out = new ArrayList<>();
        int end = offset + length, start = -1, i = offset;
        while (i + 2 < end) {
            if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) {
                if (start >= 0) out.add(trimmed(b, start, i));
                start = i + 3;
                i += 3;
            } else {
                i++;
            }
        }
        if (start >= 0 && start < end) out.add(trimmed(b, start, end));
        return out;
    }

    /** Drops the trailing zero that belongs to a following 4-byte start code. */
    private static byte[] trimmed(byte[] b, int from, int to) {
        while (to > from && b[to - 1] == 0) to--;
        byte[] nal = new byte[to - from];
        System.arraycopy(b, from, nal, 0, nal.length);
        return nal;
    }

    /** MP4 stores NAL units with a 4-byte length instead of start codes. Parameter sets and
     *  access unit delimiters are left out: the init segment already carries SPS and PPS. */
    static byte[] toLengthPrefixed(byte[] annexB, int offset, int length) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(length + 16);
        for (byte[] nal : nalUnits(annexB, offset, length)) {
            if (nal.length == 0) continue;
            int type = nal[0] & 0x1f;
            if (type == 7 || type == 8 || type == 9) continue;
            o.write(nal.length >>> 24);
            o.write(nal.length >>> 16);
            o.write(nal.length >>> 8);
            o.write(nal.length);
            o.write(nal, 0, nal.length);
        }
        return o.toByteArray();
    }

    // ---- Boxes -----------------------------------------------------------------------------

    private static final class Box {
        private final String type;
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();

        Box(String type) { this.type = type; }

        Box u8(int v)  { body.write(v); return this; }
        Box u16(int v) { body.write(v >>> 8); body.write(v); return this; }
        Box u32(int v) { u16(v >>> 16); return u16(v & 0xffff); }
        Box u64(long v) { u32((int) (v >>> 32)); return u32((int) v); }
        Box zeros(int n) { for (int i = 0; i < n; i++) body.write(0); return this; }
        Box bytes(byte[] b) { body.write(b, 0, b.length); return this; }
        Box ascii(String s) { return bytes(s.getBytes(StandardCharsets.US_ASCII)); }
        Box child(Box c) { c.writeTo(body); return this; }

        /** Unity transformation matrix. */
        Box matrix() {
            return u32(0x00010000).u32(0).u32(0).u32(0).u32(0x00010000).u32(0).u32(0).u32(0).u32(0x40000000);
        }

        int size() { return 8 + body.size(); }

        void writeTo(ByteArrayOutputStream o) {
            int size = size();
            o.write(size >>> 24); o.write(size >>> 16); o.write(size >>> 8); o.write(size);
            byte[] t = type.getBytes(StandardCharsets.US_ASCII);
            o.write(t, 0, 4);
            byte[] b = body.toByteArray();
            o.write(b, 0, b.length);
        }
    }
}
