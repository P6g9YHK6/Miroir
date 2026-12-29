package com.miroir.rtp;

import java.io.IOException;

/**
 * Cuts one track into RTP packets (RFC 3550): H.264 by RFC 6184, one NAL unit per packet or
 * split into FU-A fragments; H.265 the same way by RFC 7798; and audio as it comes, one chunk per packet. Also writes the
 * Sender Reports that let a player line the tracks up, and reads the viewer's Receiver Reports
 * to tell how well it keeps up.
 */
public final class RtpPacketizer implements com.miroir.core.Rtp.Track {

    /** Payload bytes per packet: under a 1500-byte Ethernet frame with the IP, UDP and RTP headers. */
    static final int MAX_PAYLOAD = 1400;
    private static final int HEADER = 12;
    private static final int NAL_FU_A = 28, HEVC_FU = 49;
    private static final long NTP_OFFSET_S = 2_208_988_800L; // 1900 to 1970

    private final int payloadType, ssrc, clockRate;
    private final byte[] buf = new byte[HEADER + MAX_PAYLOAD];
    private int seq;
    private long lastTs = -1;
    private long lastSentMs;
    private int packets, octets;
    // Since the last look: frames sent and lost for falling behind, and the worst RTCP fraction lost (of 256)
    private int framesSent, framesMissed, worstLost = -1;
    private volatile boolean closed;

    public RtpPacketizer(int payloadType, int clockRate, int ssrc, int firstSeq) {
        this.payloadType = payloadType;
        this.clockRate = clockRate;
        this.ssrc = ssrc;
        this.seq = firstSeq & 0xffff;
    }

    @Override public int ssrc() { return ssrc; }

    /** An encoded frame, Annex B, as packets with the marker on the last one. */
    @Override public synchronized void h264(byte[] annexB, int offset, int length, long timestamp, com.miroir.core.Rtp.Out out) throws IOException {
        video(annexB, offset, length, timestamp, false, out);
    }

    @Override public synchronized void h265(byte[] annexB, int offset, int length, long timestamp, com.miroir.core.Rtp.Out out) throws IOException {
        video(annexB, offset, length, timestamp, true, out);
    }

    private void video(byte[] annexB, int offset, int length, long timestamp, boolean hevc, com.miroir.core.Rtp.Out out) throws IOException {
        framesSent++;
        // Straight from the encoder's bytes into the packet: no copy of each unit or piece first
        int count = nals.scan(annexB, offset, length);
        for (int n = 0; n < count; n++) {
            int from = nals.start(n), to = nals.end(n);
            if (to == from) continue;
            boolean last = n == count - 1;
            if (to - from <= MAX_PAYLOAD) {
                send(annexB, from, to - from, timestamp, last, out);
                continue;
            }
            if (hevc) {
                fragmentHevc(annexB, from, to, timestamp, last, out);
                continue;
            }
            // FU-A: the NAL header's F and NRI bits with type 28, then a header with S/E and the real type
            byte indicator = (byte) ((annexB[from] & 0xe0) | NAL_FU_A);
            int type = annexB[from] & 0x1f;
            int pos = from + 1;
            while (pos < to) {
                int size = Math.min(MAX_PAYLOAD - 2, to - pos);
                boolean start = pos == from + 1, end = pos + size == to;
                head(timestamp, last && end);
                buf[HEADER] = indicator;
                buf[HEADER + 1] = (byte) ((start ? 0x80 : 0) | (end ? 0x40 : 0) | type);
                System.arraycopy(annexB, pos, buf, HEADER + 2, size);
                sent(timestamp, size + 2, out);
                pos += size;
            }
        }
    }

    /**
     * RFC 7798 fragmentation units: the 2-byte NAL header with type 49 (F, layer and TID kept),
     * then a header with S/E and the real type, then the unit's body.
     */
    private void fragmentHevc(byte[] annexB, int from, int to, long timestamp, boolean last, com.miroir.core.Rtp.Out out) throws IOException {
        byte h0 = (byte) ((annexB[from] & 0x81) | (HEVC_FU << 1)), h1 = annexB[from + 1];
        int type = (annexB[from] >> 1) & 0x3f;
        int pos = from + 2;
        while (pos < to) {
            int size = Math.min(MAX_PAYLOAD - 3, to - pos);
            boolean start = pos == from + 2, end = pos + size == to;
            head(timestamp, last && end);
            buf[HEADER] = h0;
            buf[HEADER + 1] = h1;
            buf[HEADER + 2] = (byte) ((start ? 0x80 : 0) | (end ? 0x40 : 0) | type);
            System.arraycopy(annexB, pos, buf, HEADER + 3, size);
            sent(timestamp, size + 3, out);
            pos += size;
        }
    }

    private final com.miroir.core.Nals nals = new com.miroir.core.Nals();

    /** Audio: one packet per chunk, split if it's too big, each part with its own timestamp. */
    @Override public synchronized void audio(byte[] data, int offset, int length, long timestamp, int bytesPerSample, com.miroir.core.Rtp.Out out) throws IOException {
        framesSent++;
        if (bytesPerSample <= 0 || length <= MAX_PAYLOAD) {
            send(data, offset, length, timestamp, true, out);
            return;
        }
        int step = MAX_PAYLOAD - MAX_PAYLOAD % bytesPerSample;
        for (int pos = 0; pos < length; pos += step) {
            int size = Math.min(step, length - pos);
            send(data, offset + pos, size, timestamp + pos / bytesPerSample, true, out);
        }
    }

    private void send(byte[] payload, int offset, int length, long timestamp, boolean marker, com.miroir.core.Rtp.Out out) throws IOException {
        head(timestamp, marker);
        System.arraycopy(payload, offset, buf, HEADER, length);
        sent(timestamp, length, out);
    }

    private void head(long timestamp, boolean marker) {
        buf[0] = (byte) 0x80; // version 2
        buf[1] = (byte) ((marker ? 0x80 : 0) | payloadType);
        buf[2] = (byte) (seq >> 8);
        buf[3] = (byte) seq;
        putInt(buf, 4, (int) timestamp);
        putInt(buf, 8, ssrc);
    }

    private void sent(long timestamp, int length, com.miroir.core.Rtp.Out out) throws IOException {
        seq = (seq + 1) & 0xffff;
        lastTs = timestamp & 0xffffffffL;
        lastSentMs = System.currentTimeMillis();
        packets++;
        octets += length;
        out.packet(buf, HEADER + length);
    }

    /** A Sender Report for now, or null before the first packet. */
    synchronized byte[] senderReport(long nowMs) {
        if (lastTs < 0) return null;
        return senderReport(nowMs, lastTs + (nowMs - lastSentMs) * clockRate / 1000);
    }

    /**
     * A Sender Report saying the stream's time {@code ts} is {@code nowMs}, or null before the
     * first packet. With every track's time taken from the one clock, players line them up exactly.
     */
    @Override public synchronized byte[] senderReport(long nowMs, long ts) {
        if (lastTs < 0) return null;
        long seconds = nowMs / 1000 + NTP_OFFSET_S;
        long fraction = ((nowMs % 1000) << 32) / 1000;
        byte[] sr = new byte[28];
        sr[0] = (byte) 0x80;
        sr[1] = (byte) 200;
        sr[3] = 6; // length in 32-bit words, minus one
        putInt(sr, 4, ssrc);
        putInt(sr, 8, (int) seconds);
        putInt(sr, 12, (int) fraction);
        putInt(sr, 16, (int) ts);
        putInt(sr, 20, packets);
        putInt(sr, 24, octets);
        return sr;
    }

    @Override public synchronized void missed(int frames) { framesMissed += frames; }

    /** Reads the report blocks about this track in Receiver and Sender Reports (RFC 3550 6.4). */
    @Override public boolean rtcp(byte[] data, int offset, int length) {
        boolean about = false;
        int end = offset + Math.min(length, data.length - offset);
        int at = offset;
        while (at + 8 <= end) {
            if ((data[at] & 0xc0) != 0x80) return about; // not version 2
            int count = data[at] & 0x1f, type = data[at + 1] & 0xff;
            int size = (((data[at + 2] & 0xff) << 8 | (data[at + 3] & 0xff)) + 1) * 4;
            if (at + size > end) return about;
            int blocks = type == 201 ? at + 8 : type == 200 ? at + 28 : -1;
            for (int i = 0; blocks >= 0 && i < count && blocks + 24 * (i + 1) <= at + size; i++) {
                int b = blocks + 24 * i;
                if (getInt(data, b) == ssrc) {
                    lost(data[b + 4] & 0xff);
                    about = true;
                }
            }
            at += size;
        }
        return about;
    }

    private synchronized void lost(int fraction) { worstLost = Math.max(worstLost, fraction); }

    /**
     * Since the last call: the share of frames sent rather than lost for falling behind, and of
     * packets that reached the viewer by its reports, whichever is worse; -1 with neither.
     */
    synchronized float delivered() {
        float share = -1;
        int made = framesSent + framesMissed;
        if (made > 0) share = framesSent / (float) made;
        if (worstLost >= 0) share = Math.min(share < 0 ? 1 : share, 1 - worstLost / 256f);
        framesSent = framesMissed = 0;
        worstLost = -1;
        return share;
    }

    @Override public void close() { closed = true; }

    boolean closed() { return closed; }

    static int getInt(byte[] b, int at) {
        return (b[at] & 0xff) << 24 | (b[at + 1] & 0xff) << 16 | (b[at + 2] & 0xff) << 8 | (b[at + 3] & 0xff);
    }

    static void putInt(byte[] b, int at, int v) {
        b[at] = (byte) (v >> 24);
        b[at + 1] = (byte) (v >> 16);
        b[at + 2] = (byte) (v >> 8);
        b[at + 3] = (byte) v;
    }
}
