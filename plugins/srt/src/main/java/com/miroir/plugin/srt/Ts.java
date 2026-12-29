package com.miroir.plugin.srt;

import com.miroir.core.CodecConfig;

import java.io.ByteArrayOutputStream;

/**
 * MPEG-TS, as SRT servers take it: H.264 on PID 0x100 (with the clock), AAC in ADTS on 0x101,
 * the tables again before each keyframe.
 */
final class Ts {
    static final int PACKET = 188, PMT_PID = 0x1000, VIDEO_PID = 0x100, AUDIO_PID = 0x101;
    /** An access unit delimiter, which some decoders want in TS */
    private static final byte[] AUD = {0, 0, 0, 1, 9, (byte) 0xF0};
    /** H.265's: type 35, any picture type */
    private static final byte[] AUD_HEVC = {0, 0, 0, 1, 0x46, 0x01, 0x50};

    private final int[] counters = new int[0x2000];
    private boolean sound;
    private int pmtVersion;
    private boolean tablesSent;
    // The picture in H.265 (stream type 0x24), else H.264 (0x1B)
    private boolean hevc;

    /** Whether the tables list a sound track; a change sends new ones. */
    void sound(boolean on) {
        if (on == sound) return;
        sound = on;
        pmtVersion = (pmtVersion + 1) & 31;
        tablesSent = false;
    }

    /**
     * A frame in Annex B; keyframes get SPS and PPS in front. {@code pts} in 90 kHz; the clock
     * goes 100 ms behind it.
     */
    void video(byte[] frame, int length, long pts, boolean key, byte[] sps, byte[] pps, ByteArrayOutputStream out) {
        video(frame, length, pts, key, sps != null && pps != null ? CodecConfig.h264(sps, pps) : null, out);
    }

    /** The same for either codec: H.265 gets its VPS, SPS and PPS in front of keyframes. */
    void video(byte[] frame, int length, long pts, boolean key, CodecConfig config, ByteArrayOutputStream out) {
        boolean h265 = config != null && config.isH265();
        if (h265 != hevc) {
            hevc = h265;
            pmtVersion = (pmtVersion + 1) & 31;
            tablesSent = false;
        }
        if (key || !tablesSent) tables(out);
        ByteArrayOutputStream es = new ByteArrayOutputStream(length + 64);
        byte[] aud = hevc ? AUD_HEVC : AUD;
        es.write(aud, 0, aud.length);
        if (key && config != null) {
            byte[] sets = config.annexB();
            es.write(sets, 0, sets.length);
        }
        es.write(frame, 0, length);
        // Video PES may leave its length at 0: unbounded
        pes(VIDEO_PID, 0xE0, es.toByteArray(), pts, false, key, Math.max(0, pts - 9000), out);
    }

    /** One raw AAC frame, given its AudioSpecificConfig. */
    void audio(byte[] aac, long pts, byte[] config, int channels, ByteArrayOutputStream out) {
        if (!tablesSent) tables(out);
        byte[] es = new byte[aac.length + 7];
        adts(es, aac.length, config, channels);
        System.arraycopy(aac, 0, es, 7, aac.length);
        pes(AUDIO_PID, 0xC0, es, pts, true, false, -1, out);
    }

    /** The 7 bytes of an ADTS header, without CRC. */
    static void adts(byte[] b, int payload, byte[] config, int channels) {
        int objectType = (config[0] & 0xff) >> 3;
        int rateIndex = ((config[0] & 7) << 1) | ((config[1] & 0xff) >> 7);
        int full = payload + 7;
        b[0] = (byte) 0xFF;
        b[1] = (byte) 0xF1;
        b[2] = (byte) (((objectType - 1) << 6) | (rateIndex << 2) | ((channels >> 2) & 1));
        b[3] = (byte) (((channels & 3) << 6) | ((full >> 11) & 3));
        b[4] = (byte) ((full >> 3) & 0xFF);
        b[5] = (byte) (((full & 7) << 5) | 0x1F);
        b[6] = (byte) 0xFC;
    }

    private void tables(ByteArrayOutputStream out) {
        // PAT: program 1 at the PMT's PID
        byte[] pat = {0x00, (byte) 0xB0, 0x0D, 0x00, 0x01, (byte) 0xC1, 0x00, 0x00, 0x00, 0x01,
            (byte) (0xE0 | (PMT_PID >> 8)), (byte) PMT_PID, 0, 0, 0, 0};
        section(0, pat, out);
        int streams = sound ? 2 : 1;
        int len = 13 + streams * 5;
        byte[] pmt = new byte[3 + len];
        int i = 0;
        pmt[i++] = 0x02;
        pmt[i++] = (byte) (0xB0 | (len >> 8));
        pmt[i++] = (byte) len;
        pmt[i++] = 0x00;
        pmt[i++] = 0x01;
        pmt[i++] = (byte) (0xC1 | (pmtVersion << 1));
        pmt[i++] = 0;
        pmt[i++] = 0;
        pmt[i++] = (byte) (0xE0 | (VIDEO_PID >> 8));
        pmt[i++] = (byte) VIDEO_PID;
        pmt[i++] = (byte) 0xF0;
        pmt[i++] = 0;
        i = stream(pmt, i, hevc ? 0x24 : 0x1B, VIDEO_PID);
        if (sound) i = stream(pmt, i, 0x0F, AUDIO_PID);
        section(PMT_PID, pmt, out);
        tablesSent = true;
    }

    private static int stream(byte[] b, int i, int type, int pid) {
        b[i++] = (byte) type;
        b[i++] = (byte) (0xE0 | (pid >> 8));
        b[i++] = (byte) pid;
        b[i++] = (byte) 0xF0;
        b[i++] = 0;
        return i;
    }

    /** A table in one packet: its last 4 bytes get the CRC. */
    private void section(int pid, byte[] table, ByteArrayOutputStream out) {
        int crc = crc32(table, table.length - 4);
        table[table.length - 4] = (byte) (crc >>> 24);
        table[table.length - 3] = (byte) (crc >>> 16);
        table[table.length - 2] = (byte) (crc >>> 8);
        table[table.length - 1] = (byte) crc;
        byte[] p = new byte[PACKET];
        java.util.Arrays.fill(p, (byte) 0xFF);
        p[0] = 0x47;
        p[1] = (byte) (0x40 | (pid >> 8));
        p[2] = (byte) pid;
        p[3] = (byte) (0x10 | next(pid));
        p[4] = 0;
        System.arraycopy(table, 0, p, 5, table.length);
        out.write(p, 0, PACKET);
    }

    private void pes(int pid, int streamId, byte[] es, long pts, boolean sized, boolean key, long pcr, ByteArrayOutputStream out) {
        byte[] head = new byte[14];
        head[2] = 1;
        head[3] = (byte) streamId;
        int pesLength = sized ? es.length + 8 : 0;
        if (pesLength > 0xFFFF) pesLength = 0;
        head[4] = (byte) (pesLength >> 8);
        head[5] = (byte) pesLength;
        head[6] = (byte) 0x80;
        head[7] = (byte) 0x80;
        head[8] = 5;
        pts &= 0x1FFFFFFFFL;
        head[9] = (byte) (0x21 | ((pts >> 29) & 0x0E));
        head[10] = (byte) (pts >> 22);
        head[11] = (byte) (((pts >> 14) & 0xFE) | 1);
        head[12] = (byte) (pts >> 7);
        head[13] = (byte) (((pts << 1) & 0xFE) | 1);
        byte[] data = new byte[head.length + es.length];
        System.arraycopy(head, 0, data, 0, head.length);
        System.arraycopy(es, 0, data, head.length, es.length);

        int at = 0;
        boolean first = true;
        while (at < data.length) {
            byte[] p = new byte[PACKET];
            p[0] = 0x47;
            p[1] = (byte) ((first ? 0x40 : 0) | (pid >> 8));
            p[2] = (byte) pid;
            int i = 4;
            // The first packet of a frame carries the clock and, for a keyframe, says it starts there
            boolean withPcr = first && pcr >= 0;
            int adaptation = withPcr ? 8 : 0;
            int room = PACKET - 4 - (adaptation > 0 ? adaptation : 0);
            int left = data.length - at;
            int stuffing = 0;
            if (left < room) {
                stuffing = room - left;
                if (adaptation == 0) {
                    // An adaptation field of its own, at least its length byte
                    adaptation = 1;
                    stuffing -= 1;
                    if (stuffing > 0) {
                        adaptation = 2;
                        stuffing -= 1;
                    }
                }
            }
            boolean hasAdaptation = adaptation > 0 || stuffing > 0;
            p[3] = (byte) ((hasAdaptation ? 0x30 : 0x10) | next(pid));
            if (hasAdaptation) {
                int fieldLength = adaptation - 1 + stuffing;
                p[i++] = (byte) fieldLength;
                if (adaptation > 1 || stuffing > 0 || withPcr) {
                    if (fieldLength > 0) {
                        p[i++] = (byte) ((withPcr ? 0x10 : 0) | (first && key ? 0x40 : 0));
                        if (withPcr) {
                            long base = pcr & 0x1FFFFFFFFL;
                            p[i++] = (byte) (base >> 25);
                            p[i++] = (byte) (base >> 17);
                            p[i++] = (byte) (base >> 9);
                            p[i++] = (byte) (base >> 1);
                            p[i++] = (byte) (((base & 1) << 7) | 0x7E);
                            p[i++] = 0;
                        }
                        for (int s = 0; s < stuffing; s++) p[i++] = (byte) 0xFF;
                    }
                }
            }
            int n = Math.min(PACKET - i, data.length - at);
            System.arraycopy(data, at, p, i, n);
            at += n;
            out.write(p, 0, PACKET);
            first = false;
        }
    }

    private int next(int pid) {
        int c = counters[pid];
        counters[pid] = (c + 1) & 15;
        return c;
    }

    static int crc32(byte[] b, int length) {
        int crc = 0xFFFFFFFF;
        for (int i = 0; i < length; i++) {
            crc ^= (b[i] & 0xff) << 24;
            for (int k = 0; k < 8; k++) crc = (crc & 0x80000000) != 0 ? (crc << 1) ^ 0x04C11DB7 : crc << 1;
        }
        return crc;
    }
}
