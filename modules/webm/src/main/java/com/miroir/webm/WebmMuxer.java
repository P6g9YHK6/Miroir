package com.miroir.webm;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Just enough WebM (Matroska) to stream live Opus to a browser's MediaSource: a header with
 * one audio track, then one small cluster per Opus packet so any viewer can join at any packet.
 */
final class WebmMuxer {

    static final int ID_EBML = 0x1A45DFA3, ID_SEGMENT = 0x18538067, ID_INFO = 0x1549A966,
        ID_TRACKS = 0x1654AE6B, ID_TRACK_ENTRY = 0xAE, ID_CLUSTER = 0x1F43B675,
        ID_TIMESTAMP = 0xE7, ID_SIMPLE_BLOCK = 0xA3;

    /** Opus encoders delay their output by this many 48 kHz samples (libopus' lookahead). */
    static final int PRE_SKIP = 312;

    private WebmMuxer() {}

    /** EBML header, an open-ended Segment, Info and the Opus track. */
    static byte[] header(int channels, int sampleRate) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(256);
        element(o, ID_EBML, concat(
            uintElement(0x4286, 1),          // EBMLVersion
            uintElement(0x42F7, 1),          // EBMLReadVersion
            uintElement(0x42F2, 4),          // EBMLMaxIDLength
            uintElement(0x42F3, 8),          // EBMLMaxSizeLength
            stringElement(0x4282, "webm"),   // DocType
            uintElement(0x4287, 4),          // DocTypeVersion
            uintElement(0x4285, 2)));        // DocTypeReadVersion
        writeId(o, ID_SEGMENT);
        // Unknown size: the segment lasts as long as the stream
        o.write(new byte[]{0x01, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}, 0, 8);
        element(o, ID_INFO, concat(
            uintElement(0x2AD7B1, 1_000_000),  // TimestampScale: milliseconds
            stringElement(0x4D80, "Miroir"),   // MuxingApp
            stringElement(0x5741, "Miroir"))); // WritingApp
        byte[] audio = concat(
            floatElement(0xB5, sampleRate),     // SamplingFrequency
            uintElement(0x9F, channels));       // Channels
        element(o, ID_TRACKS, elementBytes(ID_TRACK_ENTRY, concat(
            uintElement(0xD7, 1),               // TrackNumber
            uintElement(0x73C5, 1),             // TrackUID
            uintElement(0x83, 2),               // TrackType: audio
            stringElement(0x86, "A_OPUS"),      // CodecID
            elementBytes(0x63A2, opusHead(channels, sampleRate)), // CodecPrivate
            uintElement(0x56AA, PRE_SKIP * 1_000_000_000L / 48000), // CodecDelay, ns
            uintElement(0x56BB, 80_000_000L),   // SeekPreRoll, ns
            elementBytes(0xE1, audio))));
        return o.toByteArray();
    }

    /** A cluster holding one Opus packet at {@code timestampMs}. Built in one pass, 50 times a second. */
    static byte[] cluster(long timestampMs, byte[] packet, int offset, int length) {
        int stampBytes = 1;
        while (stampBytes < 8 && (timestampMs >>> (8 * stampBytes)) != 0) stampBytes++;
        int stamp = idBytes(ID_TIMESTAMP) + sizeBytes(stampBytes) + stampBytes;
        int block = 4 + length;
        int inner = stamp + idBytes(ID_SIMPLE_BLOCK) + sizeBytes(block) + block;
        ByteBuffer o = ByteBuffer.allocate(idBytes(ID_CLUSTER) + sizeBytes(inner) + inner);
        putId(o, ID_CLUSTER);
        putSize(o, inner);
        putId(o, ID_TIMESTAMP);
        putSize(o, stampBytes);
        for (int i = stampBytes - 1; i >= 0; i--) o.put((byte) (timestampMs >>> (8 * i)));
        putId(o, ID_SIMPLE_BLOCK);
        putSize(o, block);
        o.put((byte) 0x81);           // track 1
        o.put((byte) 0).put((byte) 0); // timestamp relative to the cluster
        o.put((byte) 0x80);           // keyframe: every Opus packet decodes on its own
        o.put(packet, offset, length);
        return o.array();
    }

    private static int idBytes(int id) {
        return (id & 0xFF000000) != 0 ? 4 : (id & 0xFF0000) != 0 ? 3 : (id & 0xFF00) != 0 ? 2 : 1;
    }

    private static void putId(ByteBuffer o, int id) {
        for (int i = idBytes(id) - 1; i >= 0; i--) o.put((byte) (id >>> (8 * i)));
    }

    /** As {@link #writeSize} counts them. */
    private static int sizeBytes(long size) {
        int n = 1;
        while (n < 8 && size >= (1L << (7 * n)) - 1) n++;
        return n;
    }

    private static void putSize(ByteBuffer o, long size) {
        int n = sizeBytes(size);
        long v = size | (1L << (7 * n));
        for (int i = n - 1; i >= 0; i--) o.put((byte) (v >>> (8 * i)));
    }

    /** The Ogg-style identification header Matroska stores as Opus' CodecPrivate (RFC 7845). */
    static byte[] opusHead(int channels, int sampleRate) {
        byte[] h = new byte[19];
        byte[] magic = "OpusHead".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(magic, 0, h, 0, 8);
        h[8] = 1;                      // version
        h[9] = (byte) channels;
        h[10] = (byte) (PRE_SKIP & 0xff);
        h[11] = (byte) (PRE_SKIP >> 8);
        h[12] = (byte) (sampleRate & 0xff);
        h[13] = (byte) ((sampleRate >> 8) & 0xff);
        h[14] = (byte) ((sampleRate >> 16) & 0xff);
        h[15] = (byte) ((sampleRate >> 24) & 0xff);
        // output gain 0, channel mapping family 0 (mono or stereo)
        return h;
    }

    // ---- EBML ------------------------------------------------------------------------------

    static byte[] elementBytes(int id, byte[] data) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(data.length + 12);
        element(o, id, data);
        return o.toByteArray();
    }

    private static void element(ByteArrayOutputStream o, int id, byte[] data) {
        writeId(o, id);
        writeSize(o, data.length);
        o.write(data, 0, data.length);
    }

    private static byte[] uintElement(int id, long value) {
        int n = 1;
        while (n < 8 && (value >>> (8 * n)) != 0) n++;
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[n - 1 - i] = (byte) (value >>> (8 * i));
        return elementBytes(id, b);
    }

    private static byte[] floatElement(int id, double value) {
        long bits = Double.doubleToLongBits(value);
        byte[] b = new byte[8];
        for (int i = 0; i < 8; i++) b[7 - i] = (byte) (bits >>> (8 * i));
        return elementBytes(id, b);
    }

    private static byte[] stringElement(int id, String value) {
        return elementBytes(id, value.getBytes(StandardCharsets.UTF_8));
    }

    /** IDs already carry their length marker, so they're written as their raw bytes. */
    private static void writeId(ByteArrayOutputStream o, int id) {
        int n = (id & 0xFF000000) != 0 ? 4 : (id & 0xFF0000) != 0 ? 3 : (id & 0xFF00) != 0 ? 2 : 1;
        for (int i = n - 1; i >= 0; i--) o.write((id >>> (8 * i)) & 0xff);
    }

    /** Variable-length size: the smallest of 1 to 8 bytes that fits, never the all-ones "unknown". */
    static void writeSize(ByteArrayOutputStream o, long size) {
        int n = 1;
        while (n < 8 && size >= (1L << (7 * n)) - 1) n++;
        long v = size | (1L << (7 * n));
        for (int i = n - 1; i >= 0; i--) o.write((int) ((v >>> (8 * i)) & 0xff));
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }
}
