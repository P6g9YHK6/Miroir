package com.miroir.rtmp;

import com.miroir.core.Nals;

import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/** The bodies of FLV's tags, which RTMP's audio, video and data messages carry. */
final class Flv {
    private Flv() {}

    static final int AVC = 7, AAC = 10;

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
        int n = nals.scan(frame, 0, length);
        int size = 5;
        for (int i = 0; i < n; i++) if (kept(frame, nals.start(i), nals.end(i))) size += 4 + nals.end(i) - nals.start(i);
        if (size == 5) return null;
        byte[] out = new byte[size];
        out[0] = (byte) (key ? 0x17 : 0x27);
        out[1] = 1;      // NAL units; composition time 0: the encoder makes no B-frames
        int at = 5;
        for (int i = 0; i < n; i++) {
            int s = nals.start(i), e = nals.end(i);
            if (!kept(frame, s, e)) continue;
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

    private static boolean kept(byte[] b, int start, int end) {
        if (end <= start) return false;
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
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("duration", 0);
        if (width > 0) {
            m.put("width", width);
            m.put("height", height);
            m.put("videocodecid", AVC);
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
