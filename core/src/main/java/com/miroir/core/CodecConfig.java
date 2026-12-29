package com.miroir.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What a picture encoder settled on, for any codec: its id and the parameter sets a decoder
 * needs first, without start codes (H.264: SPS then PPS; HEVC: VPS, SPS, PPS).
 */
public final class CodecConfig {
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

    public boolean isH264() { return "h264".equals(codec) && sets.size() >= 2; }

    /** Set {@code i}, or null. */
    public byte[] get(int i) { return i < sets.size() ? sets.get(i) : null; }
}
