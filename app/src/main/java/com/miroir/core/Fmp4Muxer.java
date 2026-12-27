package com.miroir.core;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Fragmented MP4 (ISO BMFF) for one live H.264 track, as a browser's MediaSource expects it:
 * an init segment (ftyp + moov), then one moof + mdat fragment per frame. A sound track can go
 * along as track 2 (see {@link Sound}), in fragments of its own between the frames.
 */
public final class Fmp4Muxer {

    public static final int TIMESCALE = 90_000;

    private final byte[] sps, pps;
    private final int width, height;
    private int sequence;

    /** {@code sps} and {@code pps} are single NAL units, without start codes. */
    public Fmp4Muxer(byte[] sps, byte[] pps, int width, int height) {
        this.sps = sps;
        this.pps = pps;
        this.width = width;
        this.height = height;
    }

    /** RFC 6381 codec string for MediaSource.isTypeSupported / addSourceBuffer, e.g. avc1.42c01f. */
    public String codecString() {
        return String.format(Locale.ROOT, "avc1.%02x%02x%02x", sps[1] & 0xff, sps[2] & 0xff, sps[3] & 0xff);
    }

    public byte[] initSegment() { return initSegment(null); }

    /** With {@code sound}, the picture is track 1 and the sound track 2. */
    public byte[] initSegment(Sound sound) {
        Box ftyp = new Box("ftyp").ascii("iso5").u32(512).ascii("iso5").ascii("iso6").ascii("avc1").ascii("mp41");

        Box mvhd = new Box("mvhd").u32(0).u32(0).u32(0).u32(1000).u32(0)
            .u32(0x00010000).u16(0x0100).zeros(10).matrix().zeros(24).u32(sound != null ? 3 : 2);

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
        Box moov = new Box("moov").child(mvhd).child(trak);
        if (sound != null) {
            moov.child(sound.trak(dinf));
            mvex.child(new Box("trex").u32(0).u32(Sound.TRACK).u32(1).u32(0).u32(0).u32(0));
        }
        moov.child(mvex);

        ByteArrayOutputStream o = new ByteArrayOutputStream(1024);
        ftyp.writeTo(o);
        moov.writeTo(o);
        return o.toByteArray();
    }

    /**
     * One frame as moof + mdat. {@code annexB} is the encoder output (start-code delimited);
     * {@code ptsUs} is its timestamp and {@code durationUs} the expected time to the next frame.
     */
    public byte[] fragment(byte[] annexB, int offset, int length, long ptsUs, long durationUs, boolean key) {
        // Written in one pass into one array: the boxes before the frame always take the same room
        int nals = nalsFound.scan(annexB, offset, length);
        int sampleSize = 0;
        for (int i = 0; i < nals; i++) {
            if (kept(annexB, i)) sampleSize += 4 + nalsFound.end(i) - nalsFound.start(i);
        }
        long baseTime = ptsUs * TIMESCALE / 1_000_000;
        int duration = (int) Math.max(1, durationUs * TIMESCALE / 1_000_000);
        // Sample flags: keyframes depend on nothing; others depend on earlier frames
        int flags = key ? 0x02000000 : 0x01010000;

        ByteBuffer o = ByteBuffer.allocate(MOOF_SIZE + 8 + sampleSize);
        head(o, MOOF_SIZE, "moof");
        head(o, 16, "mfhd").putInt(0).putInt(sequence + 1);
        head(o, MOOF_SIZE - 24, "traf");
        head(o, 16, "tfhd").putInt(0x020000).putInt(1);              // default-base-is-moof, track 1
        head(o, 20, "tfdt").putInt(0x01000000).putLong(baseTime);   // version 1: 64-bit time
        // trun's data offset counts from the start of moof to the sample bytes in mdat;
        // data-offset, sample-duration, sample-size and sample-flags present
        head(o, 32, "trun").putInt(0x000701).putInt(1).putInt(MOOF_SIZE + 8).putInt(duration).putInt(sampleSize).putInt(flags);
        head(o, 8 + sampleSize, "mdat");
        for (int i = 0; i < nals; i++) {
            if (!kept(annexB, i)) continue;
            int from = nalsFound.start(i), to = nalsFound.end(i);
            o.putInt(to - from).put(annexB, from, to - from);
        }
        sequence++;
        return o.array();
    }

    /** What a sound track is: its sample entry, its rate and its codec string. */
    public static final class Sound {
        public static final int TRACK = 2;

        public final String codec;
        public final int rate, channels;
        private final Box entry;
        private int sequence;

        private Sound(String codec, int rate, int channels, Box entry) {
            this.codec = codec;
            this.rate = rate;
            this.channels = channels;
            this.entry = entry;
        }

        /** Opus in MP4 (the "Opus" sample entry and its dOps box, from the Opus-in-ISOBMFF spec). */
        public static Sound opus(int channels, int preSkip) {
            Box dOps = new Box("dOps").u8(0).u8(channels).u16(preSkip).u32(48_000).u16(0).u8(0);
            return new Sound("opus", 48_000, channels, audioEntry("Opus", channels, 48_000).child(dOps));
        }

        /** AAC-LC from its two-byte AudioSpecificConfig, as an encoder hands it over (csd-0). */
        public static Sound aac(byte[] config, int rate, int channels) {
            // ES descriptor: the decoder config with the AudioSpecificConfig inside, then the SL config
            Box esds = new Box("esds").u32(0)
                .u8(0x03).u8(23 + config.length).u16(0).u8(0)
                .u8(0x04).u8(15 + config.length).u8(0x40).u8(0x15).zeros(3).u32(0).u32(0)
                .u8(0x05).u8(config.length).bytes(config)
                .u8(0x06).u8(1).u8(0x02);
            return new Sound("mp4a.40.2", rate, channels, audioEntry("mp4a", channels, rate).child(esds));
        }

        private static Box audioEntry(String type, int channels, int rate) {
            return new Box(type).zeros(6).u16(1)   // data_reference_index
                .zeros(8).u16(channels).u16(16).u16(0).u16(0).u32(rate << 16);
        }

        private Box trak(Box dinf) {
            Box tkhd = new Box("tkhd").u32(3).u32(0).u32(0).u32(TRACK).u32(0).u32(0).zeros(8)
                .u16(0).u16(1).u16(0x0100).u16(0).matrix().u32(0).u32(0);
            Box mdhd = new Box("mdhd").u32(0).u32(0).u32(0).u32(rate).u32(0).u16(0x55c4).u16(0);
            Box hdlr = new Box("hdlr").u32(0).u32(0).ascii("soun").zeros(12).bytes("Miroir\0".getBytes(StandardCharsets.US_ASCII));
            Box stbl = new Box("stbl")
                .child(new Box("stsd").u32(0).u32(1).child(entry))
                .child(new Box("stts").u32(0).u32(0))
                .child(new Box("stsc").u32(0).u32(0))
                .child(new Box("stsz").u32(0).u32(0).u32(0))
                .child(new Box("stco").u32(0).u32(0));
            Box minf = new Box("minf").child(new Box("smhd").u32(0).u32(0)).child(dinf).child(stbl);
            return new Box("trak").child(tkhd).child(new Box("mdia").child(mdhd).child(hdlr).child(minf));
        }

        /**
         * Packets as one moof + mdat on track 2: {@code packets[i]} holds {@code samples[i]}
         * samples, the first of them starting at {@code ptsUs}.
         */
        public synchronized byte[] fragment(List<byte[]> packets, int[] samples, long ptsUs) {
            int n = packets.size(), data = 0;
            for (byte[] p : packets) data += p.length;
            int trun = 20 + 8 * n, traf = 8 + 16 + 20 + trun, moof = 8 + 16 + traf;
            ByteBuffer o = ByteBuffer.allocate(moof + 8 + data);
            head(o, moof, "moof");
            head(o, 16, "mfhd").putInt(0).putInt(++sequence);
            head(o, traf, "traf");
            head(o, 16, "tfhd").putInt(0x020000).putInt(TRACK);
            head(o, 20, "tfdt").putInt(0x01000000).putLong(ptsUs * rate / 1_000_000);
            // data-offset, sample-duration and sample-size present; sound samples all stand alone
            head(o, trun, "trun").putInt(0x000301).putInt(n).putInt(moof + 8);
            for (int i = 0; i < n; i++) o.putInt(samples[i]).putInt(packets.get(i).length);
            head(o, 8 + data, "mdat");
            for (byte[] p : packets) o.put(p);
            return o.array();
        }
    }

    /** moof with mfhd, and traf holding tfhd, tfdt and a one-sample trun. */
    private static final int MOOF_SIZE = 8 + 16 + 8 + 16 + 20 + 32;

    private static ByteBuffer head(ByteBuffer o, int size, String type) {
        o.putInt(size);
        for (int i = 0; i < 4; i++) o.put((byte) type.charAt(i));
        return o;
    }

    private final Nals nalsFound = new Nals();

    /**
     * The NAL units of Annex-B data, found as {@link #nalUnits} finds them but without copying
     * them out: only where each starts and ends. Reused from frame to frame.
     */
    public static final class Nals {
        private int[] bounds = new int[32];
        private int count;

        /** Returns how many units there are. */
        public int scan(byte[] b, int offset, int length) {
            count = 0;
            int end = offset + length, start = -1, i = offset;
            while (i + 2 < end) {
                if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) {
                    if (start >= 0) add(b, start, i);
                    start = i + 3;
                    i += 3;
                } else {
                    i++;
                }
            }
            if (start >= 0 && start < end) add(b, start, end);
            return count;
        }

        public int start(int n) { return bounds[2 * n]; }
        public int end(int n) { return bounds[2 * n + 1]; }

        private void add(byte[] b, int from, int to) {
            // Drops the trailing zero that belongs to a following 4-byte start code
            while (to > from && b[to - 1] == 0) to--;
            if (2 * count + 2 > bounds.length) bounds = java.util.Arrays.copyOf(bounds, bounds.length * 2);
            bounds[2 * count] = from;
            bounds[2 * count + 1] = to;
            count++;
        }
    }

    /** Parameter sets and access unit delimiters stay out: the init segment carries SPS and PPS. */
    private boolean kept(byte[] b, int i) {
        int from = nalsFound.start(i), to = nalsFound.end(i);
        if (to == from) return false;
        int type = b[from] & 0x1f;
        return type != 7 && type != 8 && type != 9;
    }

    // ---- H.264 bitstream -------------------------------------------------------------------

    /** Splits Annex-B data on 00 00 01 / 00 00 00 01 start codes. */
    public static List<byte[]> nalUnits(byte[] b, int offset, int length) {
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

    // ---- Boxes -----------------------------------------------------------------------------

    private static final class Box {
        private final String type;
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();

        public Box(String type) { this.type = type; }

        public Box u8(int v)  { body.write(v); return this; }
        public Box u16(int v) { body.write(v >>> 8); body.write(v); return this; }
        public Box u32(int v) { u16(v >>> 16); return u16(v & 0xffff); }
        public Box u64(long v) { u32((int) (v >>> 32)); return u32((int) v); }
        public Box zeros(int n) { for (int i = 0; i < n; i++) body.write(0); return this; }
        public Box bytes(byte[] b) { body.write(b, 0, b.length); return this; }
        public Box ascii(String s) { return bytes(s.getBytes(StandardCharsets.US_ASCII)); }
        public Box child(Box c) { c.writeTo(body); return this; }

        /** Unity transformation matrix. */
        public Box matrix() {
            return u32(0x00010000).u32(0).u32(0).u32(0).u32(0x00010000).u32(0).u32(0).u32(0).u32(0x40000000);
        }

        public int size() { return 8 + body.size(); }

        public void writeTo(ByteArrayOutputStream o) {
            int size = size();
            o.write(size >>> 24); o.write(size >>> 16); o.write(size >>> 8); o.write(size);
            byte[] t = type.getBytes(StandardCharsets.US_ASCII);
            o.write(t, 0, 4);
            byte[] b = body.toByteArray();
            o.write(b, 0, b.length);
        }
    }
}
