package com.miroir;

import java.io.IOException;
import java.util.List;

/**
 * Cuts one track into RTP packets (RFC 3550): H.264 by RFC 6184, one NAL unit per packet or
 * split into FU-A fragments, and audio as it comes, one chunk per packet. Also writes the
 * Sender Reports that let a player line the tracks up.
 */
final class RtpPacketizer {

    interface Out { void packet(byte[] data, int length) throws IOException; }

    /** Payload bytes per packet: under a 1500-byte Ethernet frame with the IP, UDP and RTP headers. */
    static final int MAX_PAYLOAD = 1400;
    private static final int HEADER = 12;
    private static final int NAL_FU_A = 28;
    private static final long NTP_OFFSET_S = 2_208_988_800L; // 1900 to 1970

    private final int payloadType, ssrc, clockRate;
    private final byte[] buf = new byte[HEADER + MAX_PAYLOAD];
    private int seq;
    private long lastTs = -1;
    private long lastSentMs;
    private int packets, octets;

    RtpPacketizer(int payloadType, int clockRate, int ssrc, int firstSeq) {
        this.payloadType = payloadType;
        this.clockRate = clockRate;
        this.ssrc = ssrc;
        this.seq = firstSeq & 0xffff;
    }

    int ssrc() { return ssrc; }

    /** An encoded frame, Annex B, as packets with the marker on the last one. */
    synchronized void h264(byte[] annexB, int offset, int length, long timestamp, Out out) throws IOException {
        List<byte[]> nals = Fmp4Muxer.nalUnits(annexB, offset, length);
        for (int n = 0; n < nals.size(); n++) {
            byte[] nal = nals.get(n);
            if (nal.length == 0) continue;
            boolean last = n == nals.size() - 1;
            if (nal.length <= MAX_PAYLOAD) {
                send(nal, 0, nal.length, timestamp, last, out);
                continue;
            }
            // FU-A: the NAL header's F and NRI bits with type 28, then a header with S/E and the real type
            byte indicator = (byte) ((nal[0] & 0xe0) | NAL_FU_A);
            int type = nal[0] & 0x1f;
            int pos = 1;
            byte[] piece = new byte[MAX_PAYLOAD];
            while (pos < nal.length) {
                int size = Math.min(MAX_PAYLOAD - 2, nal.length - pos);
                boolean start = pos == 1, end = pos + size == nal.length;
                piece[0] = indicator;
                piece[1] = (byte) ((start ? 0x80 : 0) | (end ? 0x40 : 0) | type);
                System.arraycopy(nal, pos, piece, 2, size);
                send(piece, 0, size + 2, timestamp, last && end, out);
                pos += size;
            }
        }
    }

    /** Audio: one packet per chunk, split if it's too big, each part with its own timestamp. */
    synchronized void audio(byte[] data, int offset, int length, long timestamp, int bytesPerSample, Out out) throws IOException {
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

    private void send(byte[] payload, int offset, int length, long timestamp, boolean marker, Out out) throws IOException {
        buf[0] = (byte) 0x80; // version 2
        buf[1] = (byte) ((marker ? 0x80 : 0) | payloadType);
        buf[2] = (byte) (seq >> 8);
        buf[3] = (byte) seq;
        putInt(buf, 4, (int) timestamp);
        putInt(buf, 8, ssrc);
        System.arraycopy(payload, offset, buf, HEADER, length);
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
        long ts = lastTs + (nowMs - lastSentMs) * clockRate / 1000;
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

    static void putInt(byte[] b, int at, int v) {
        b[at] = (byte) (v >> 24);
        b[at + 1] = (byte) (v >> 16);
        b[at + 2] = (byte) (v >> 8);
        b[at + 3] = (byte) v;
    }
}
