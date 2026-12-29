package com.miroir.rtmp;

import com.miroir.core.CodecConfig;
import com.miroir.core.Hevc;
import com.miroir.core.Nals;

import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/** The bodies of FLV's tags, which RTMP's audio, video and data messages carry. */
final class Flv {
    private Flv() {}

    static final int AVC = 7, AAC = 10;
    /** Enhanced RTMP's FourCC for H.265, also onMetaData's videocodecid */
    static final int HVC1 = 0x68766331;
    // Enhanced RTMP: IsExHeader, then the packet type in the low bits
    private static final int EX = 0x80, SEQUENCE_START = 0, CODED_FRAMES_X = 3;

    /** The sequence header for the encoder's configuration: AVC's, or enhanced RTMP's for H.265. */
    static byte[] config(CodecConfig c) {
        if (!c.isH265()) return avcConfig(c.get(0), c.get(1));
        byte[] record = Hevc.record(c);
        byte[] out = new byte[5 + record.length];
        out[0] = (byte) (EX | 0x10 | SEQUENCE_START);
        fourCc(out);
        System.arraycopy(record, 0, out, 5, record.length);
        return out;
    }

    private static void fourCc(byte[] out) {
        out[1] = 'h'; out[2] = 'v'; out[3] = 'c'; out[4] = '1';
    }

    /** The AVC sequence header: the decoder's configuration, from SPS and PPS without start codes. */
    static byte[] avcConfig(byte[] sps, byte[] pps) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0x17);   // keyframe, AVC
        o.write(0);      // sequence header
        o.write(0); o.write(0); o.write(0);
        o.write(1);
        o.write(sps.length > 1 ? sps[1] : 0x42);
        o.write(sps.length > 2 ? sps[2] : 0);
        o.write(sps.length > 3 ? sps[3] : 0x1f);
        o.write(0xff);   // 4-byte NAL lengths
        o.write(0xe1);   // one SPS
        o.write(sps.length >>> 8); o.write(sps.length);
        o.write(sps, 0, sps.length);
        o.write(1);      // one PPS
        o.write(pps.length >>> 8); o.write(pps.length);
        o.write(pps, 0, pps.length);
        return o.toByteArray();
    }

    /**
     * One frame from Annex B as AVCC, each NAL unit after its length. Parameter sets and
     * access unit delimiters stay out: the sequence header has them. Null when nothing's left.
     */
    static byte[] avcFrame(byte[] frame, int length, boolean key, Nals nals) {
        return frame(CodecConfig.H264, frame, length, key, nals);
    }

    /**
     * The same for {@code codec}: H.265 as enhanced RTMP's coded frames, with no composition time
     * (CodedFramesX: the encoder makes no B-frames), the header taking the same 5 bytes.
     */
    static byte[] frame(String codec, byte[] frame, int length, boolean key, Nals nals) {
        boolean hevc = CodecConfig.H265.equals(codec);
        int n = nals.scan(frame, 0, length);
        int size = 5;
        for (int i = 0; i < n; i++) if (kept(hevc, frame, nals.start(i), nals.end(i))) size += 4 + nals.end(i) - nals.start(i);
        if (size == 5) return null;
        byte[] out = new byte[size];
        if (hevc) {
            out[0] = (byte) (EX | (key ? 0x10 : 0x20) | CODED_FRAMES_X);
            fourCc(out);
        } else {
            out[0] = (byte) (key ? 0x17 : 0x27);
            out[1] = 1;      // NAL units; composition time 0: the encoder makes no B-frames
        }
        int at = 5;
        for (int i = 0; i < n; i++) {
            int s = nals.start(i), e = nals.end(i);
            if (!kept(hevc, frame, s, e)) continue;
            int len = e - s;
            out[at] = (byte) (len >>> 24);
            out[at + 1] = (byte) (len >>> 16);
            out[at + 2] = (byte) (len >>> 8);
            out[at + 3] = (byte) len;
            System.arraycopy(frame, s, out, at + 4, len);
            at += 4 + len;
        }
        return out;
    }

    private static boolean kept(boolean hevc, byte[] b, int start, int end) {
        if (end <= start) return false;
        if (hevc) return !Hevc.isSetOrDelimiter(Hevc.type(b[start]));
        int type = b[start] & 0x1f;
        return type != 7 && type != 8 && type != 9;
    }

    /** The first byte of every AAC audio tag: AAC, 44 kHz and 16 bits as FLV wants for AAC, and mono or stereo. */
    private static int aacFlags(int channels) { return 0xa0 | 0x0c | 0x02 | (channels > 1 ? 1 : 0); }

    /** The AAC sequence header: the AudioSpecificConfig. */
    static byte[] aacConfig(byte[] config, int channels) {
        byte[] out = new byte[2 + config.length];
        out[0] = (byte) aacFlags(channels);
        out[1] = 0;
        System.arraycopy(config, 0, out, 2, config.length);
        return out;
    }

    /** One raw AAC frame, without ADTS. */
    static byte[] aacFrame(byte[] packet, int channels) {
        byte[] out = new byte[2 + packet.length];
        out[0] = (byte) aacFlags(channels);
        out[1] = 1;
        System.arraycopy(packet, 0, out, 2, packet.length);
        return out;
    }

    /** @setDataFrame onMetaData, what players read first; {@code width} 0 without picture, {@code rate} 0 without sound. */
    static byte[] metadata(int width, int height, double fps, int rate, int channels) {
        return metadata(width, height, fps, rate, channels, false);
    }

    /** {@code hevc}: videocodecid is enhanced RTMP's FourCC, hvc1. */
    static byte[] metadata(int width, int height, double fps, int rate, int channels, boolean hevc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("duration", 0);
        if (width > 0) {
            m.put("width", width);
            m.put("height", height);
            m.put("videocodecid", hevc ? HVC1 : AVC);
            if (fps > 0) m.put("framerate", fps);
        }
        if (rate > 0) {
            m.put("audiocodecid", AAC);
            m.put("audiosamplerate", rate);
            m.put("audiosamplesize", 16);
            m.put("audiochannels", channels);
            m.put("stereo", channels > 1);
        }
        m.put("encoder", "Miroir");
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        Amf0.value(o, "@setDataFrame");
        Amf0.value(o, "onMetaData");
        Amf0.ecmaArray(o, m);
        return o.toByteArray();
    }
}
