package com.miroir.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What a picture encoder settled on, for any codec: its id and the parameter sets a decoder
 * needs first, without start codes (H.264: SPS then PPS; HEVC: VPS, SPS, PPS).
 */
public final class CodecConfig {
    public static final String H264 = "h264", H265 = "h265";

    public final String codec;
    public final List<byte[]> sets;

    public CodecConfig(String codec, List<byte[]> sets) {
        this.codec = codec;
        this.sets = Collections.unmodifiableList(new ArrayList<>(sets));
    }

    public static CodecConfig h264(byte[] sps, byte[] pps) {
        List<byte[]> s = new ArrayList<>();
        s.add(sps);
        s.add(pps);
        return new CodecConfig("h264", s);
    }

    /** H.264 with every distinct PPS the encoder gave, all going into avcC. */
    public static CodecConfig h264(byte[] sps, List<byte[]> pps) {
        List<byte[]> s = new ArrayList<>();
        s.add(sps);
        s.addAll(pps);
        return new CodecConfig(H264, s);
    }

    public static CodecConfig h265(byte[] vps, byte[] sps, byte[] pps) {
        List<byte[]> s = new ArrayList<>();
        s.add(vps);
        s.add(sps);
        s.add(pps);
        return new CodecConfig(H265, s);
    }

    public boolean isH264() { return H264.equals(codec) && sets.size() >= 2; }

    public boolean isH265() { return H265.equals(codec) && sets.size() >= 3; }

    /** The sets with start codes, in front of a keyframe. */
    public byte[] annexB() {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (byte[] s : sets) {
            o.write(0); o.write(0); o.write(0); o.write(1);
            o.write(s, 0, s.length);
        }
        return o.toByteArray();
    }

    /** RFC 6381 codec string: avc1.42c01f, hvc1.1.6.L93.B0. */
    public String codecString() {
        if (isH265()) return Hevc.codecString(get(1));
        byte[] sps = get(0);
        return String.format(java.util.Locale.ROOT, "avc1.%02x%02x%02x", sps[1] & 0xff, sps[2] & 0xff, sps[3] & 0xff);
    }

    /** Whether the NAL unit starting with {@code first} is a parameter set or a delimiter, kept out of frames. */
    public boolean isSetOrDelimiter(byte first) {
        if (isH265()) return Hevc.isSetOrDelimiter(Hevc.type(first));
        int t = first & 0x1f;
        return t == 7 || t == 8 || t == 9;
    }

    /** Set {@code i}, or null. */
    public byte[] get(int i) { return i < sets.size() ? sets.get(i) : null; }
}
