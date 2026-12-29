package com.miroir.core;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * H.265 (HEVC) facts the formats need: NAL unit types, what an SPS says (profile, level, size,
 * bit depths), the hvcC record for MP4 and enhanced RTMP, and the RFC 6381 codec string.
 */
public final class Hevc {
    public static final int VPS = 32, SPS = 33, PPS = 34, AUD = 35;
    /** Fragmentation units (RFC 7798) */
    public static final int FU = 49;

    private Hevc() {}

    /** The type of the NAL unit whose first header byte is {@code b}. */
    public static int type(byte b) { return (b >> 1) & 0x3f; }

    /** IRAP pictures (BLA, IDR, CRA): a decoder can start there. */
    public static boolean isKey(int type) { return type >= 16 && type <= 23; }

    /** VPS, SPS, PPS or an access unit delimiter: kept apart from the frames. */
    public static boolean isSetOrDelimiter(int type) { return type >= VPS && type <= AUD; }

    /** What an SPS says, as far as containers need it. */
    public static final class Sps {
        public int profileSpace, tier, profile, level, chroma = 1, lumaBits = 8, chromaBits = 8, subLayers = 1;
        public boolean temporalNested;
        public long compatibility;
        /** The 48 constraint flags, as 6 bytes */
        public final byte[] constraints = new byte[6];
        public int width, height;
    }

    /** Reads {@code sps}, a whole NAL unit with its 2-byte header and no start code. */
    public static Sps parse(byte[] sps) {
        Bits r = new Bits(unescape(sps, 2));
        Sps s = new Sps();
        r.skip(4);                                  // sps_video_parameter_set_id
        int maxSubLayersMinus1 = r.read(3);
        s.subLayers = maxSubLayersMinus1 + 1;
        s.temporalNested = r.read(1) == 1;
        s.profileSpace = r.read(2);
        s.tier = r.read(1);
        s.profile = r.read(5);
        s.compatibility = ((long) r.read(16) << 16) | r.read(16);
        for (int i = 0; i < 6; i++) s.constraints[i] = (byte) r.read(8);
        s.level = r.read(8);
        boolean[] profilePresent = new boolean[maxSubLayersMinus1], levelPresent = new boolean[maxSubLayersMinus1];
        for (int i = 0; i < maxSubLayersMinus1; i++) {
            profilePresent[i] = r.read(1) == 1;
            levelPresent[i] = r.read(1) == 1;
        }
        if (maxSubLayersMinus1 > 0) for (int i = maxSubLayersMinus1; i < 8; i++) r.skip(2);
        for (int i = 0; i < maxSubLayersMinus1; i++) {
            if (profilePresent[i]) r.skip(88);
            if (levelPresent[i]) r.skip(8);
        }
        r.ue();                                     // sps_seq_parameter_set_id
        s.chroma = r.ue();
        if (s.chroma == 3) r.skip(1);               // separate_colour_plane_flag
        s.width = r.ue();
        s.height = r.ue();
        if (r.read(1) == 1) {                       // conformance window, in chroma units
            int left = r.ue(), right = r.ue(), top = r.ue(), bottom = r.ue();
            int sx = s.chroma == 1 || s.chroma == 2 ? 2 : 1, sy = s.chroma == 1 ? 2 : 1;
            s.width -= sx * (left + right);
            s.height -= sy * (top + bottom);
        }
        s.lumaBits = 8 + r.ue();
        s.chromaBits = 8 + r.ue();
        return s;
    }

    /** RFC 6381 / ISO 14496-15 codec string, such as hvc1.1.6.L93.B0. */
    public static String codecString(byte[] sps) {
        Sps s = parse(sps);
        StringBuilder b = new StringBuilder("hvc1.");
        if (s.profileSpace > 0) b.append((char) ('A' + s.profileSpace - 1));
        b.append(s.profile).append('.');
        // The compatibility flags in reverse bit order
        long reversed = 0;
        for (int i = 0; i < 32; i++) if ((s.compatibility & (1L << i)) != 0) reversed |= 1L << (31 - i);
        b.append(Long.toHexString(reversed).toUpperCase(Locale.ROOT)).append('.');
        b.append(s.tier == 1 ? 'H' : 'L').append(s.level);
        int last = 5;
        while (last >= 0 && s.constraints[last] == 0) last--;
        for (int i = 0; i <= last; i++) b.append('.').append(Integer.toHexString(s.constraints[i] & 0xff).toUpperCase(Locale.ROOT));
        return b.toString();
    }

    /** The HEVCDecoderConfigurationRecord (hvcC's body) with 4-byte NAL lengths. */
    public static byte[] record(CodecConfig c) {
        byte[] vps = c.get(0), sps = c.get(1), pps = c.get(2);
        Sps s = parse(sps);
        ByteArrayOutputStream o = new ByteArrayOutputStream(64 + vps.length + sps.length + pps.length);
        o.write(1);
        o.write((s.profileSpace << 6) | (s.tier << 5) | s.profile);
        for (int i = 3; i >= 0; i--) o.write((int) (s.compatibility >>> (8 * i)));
        o.write(s.constraints, 0, 6);
        o.write(s.level);
        o.write(0xf0); o.write(0x00);              // min_spatial_segmentation_idc 0
        o.write(0xfc);                              // parallelismType unknown
        o.write(0xfc | s.chroma);
        o.write(0xf8 | (s.lumaBits - 8));
        o.write(0xf8 | (s.chromaBits - 8));
        o.write(0); o.write(0);                     // avgFrameRate unknown
        o.write((s.subLayers << 3) | (s.temporalNested ? 4 : 0) | 3);
        o.write(3);
        int[] types = {VPS, SPS, PPS};
        byte[][] sets = {vps, sps, pps};
        for (int i = 0; i < 3; i++) {
            o.write(0x80 | types[i]);               // array_completeness
            o.write(0); o.write(1);
            o.write(sets[i].length >>> 8); o.write(sets[i].length);
            o.write(sets[i], 0, sets[i].length);
        }
        return o.toByteArray();
    }

    /**
     * VPS, SPS and PPS out of an encoder's codec-specific data (Annex B, as Android's csd-0
     * holds them), or null when one is missing.
     */
    public static CodecConfig fromAnnexB(byte[] b, int offset, int length) {
        byte[] vps = null, sps = null, pps = null;
        for (byte[] u : Nals.units(b, offset, length)) {
            if (u.length < 2) continue;
            int t = type(u[0]);
            if (t == VPS && vps == null) vps = u;
            else if (t == SPS && sps == null) sps = u;
            else if (t == PPS && pps == null) pps = u;
        }
        if (vps == null || sps == null || pps == null) return null;
        List<byte[]> sets = new ArrayList<>();
        sets.add(vps);
        sets.add(sps);
        sets.add(pps);
        return new CodecConfig(CodecConfig.H265, sets);
    }

    /** The RBSP of a NAL unit: emulation prevention bytes dropped, after its {@code header} bytes. */
    static byte[] unescape(byte[] nal, int header) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(nal.length);
        int zeros = 0;
        for (int i = header; i < nal.length; i++) {
            int v = nal[i] & 0xff;
            if (zeros >= 2 && v == 3) { zeros = 0; continue; }
            zeros = v == 0 ? zeros + 1 : 0;
            o.write(v);
        }
        return o.toByteArray();
    }

    /** Reads bits and Exp-Golomb numbers; past the end it reads zeros. */
    static final class Bits {
        private final byte[] b;
        private int at;

        Bits(byte[] b) { this.b = b; }

        int read(int n) {
            int v = 0;
            for (int i = 0; i < n; i++) {
                int byteAt = at >> 3;
                int bit = byteAt < b.length ? (b[byteAt] >> (7 - (at & 7))) & 1 : 0;
                v = (v << 1) | bit;
                at++;
            }
            return v;
        }

        void skip(int n) { at += n; }

        int ue() {
            int zeros = 0;
            while (read(1) == 0 && zeros < 32) zeros++;
            return (1 << zeros) - 1 + read(zeros);
        }
    }
}
