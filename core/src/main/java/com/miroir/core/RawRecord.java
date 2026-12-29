package com.miroir.core;

import java.nio.ByteBuffer;

/**
 * One encoded H.264 or H.265 frame as the encoder hands it to RTSP and raw viewers: its size
 * (4 bytes), 1 if it's a keyframe, its time in µs (8 bytes), then Annex B, with the parameter
 * sets in front of a frame that doesn't start with them.
 */
public final class RawRecord {
    private RawRecord() {}

    public static final int HEADER = 13;

    public static byte[] make(byte[] parameterSets, byte[] frame, long ptsUs, boolean key) {
        return make(parameterSets, frame, frame.length, ptsUs, key);
    }

    /** The first {@code length} bytes of {@code frame}. */
    public static byte[] make(byte[] parameterSets, byte[] frame, int length, long ptsUs, boolean key) {
        byte[] prefix = parameterSets != null && !startsWithSps(frame, length) ? parameterSets : new byte[0];
        return ByteBuffer.allocate(HEADER + prefix.length + length)
            .putInt(prefix.length + length).put((byte) (key ? 1 : 0)).putLong(ptsUs)
            .put(prefix).put(frame, 0, length).array();
    }

    private static boolean startsWithSps(byte[] frame, int length) {
        int i = 0;
        while (i < length && frame[i] == 0) i++;
        // An H.264 SPS, or an H.265 VPS
        return i + 1 < length && frame[i] == 1 && ((frame[i + 1] & 0x1f) == 7 || frame[i + 1] == 0x40);
    }

    /** NAL units with a 4-byte start code before each. */
    public static byte[] withStartCodes(byte[]... nals) {
        int size = 0;
        for (byte[] n : nals) size += 4 + n.length;
        ByteBuffer b = ByteBuffer.allocate(size);
        for (byte[] n : nals) b.putInt(1).put(n);
        return b.array();
    }
}
