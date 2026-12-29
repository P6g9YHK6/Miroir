package com.miroir.whip;

/** The RTCP feedback a WebRTC server sends (RFC 4585, 5104): keyframe requests and lost packets. */
final class Rtcp {
    private Rtcp() {}

    interface Feedback {
        /** A Picture Loss Indication or a Full Intra Request: a keyframe is due. */
        void keyframe();

        /** The server lost the packet {@code seq} of {@code ssrc}. */
        void lost(int ssrc, int seq);
    }

    /** Goes through a compound packet. */
    static void read(byte[] b, int length, Feedback f) {
        int at = 0;
        while (at + 8 <= length) {
            if ((b[at] & 0xc0) != 0x80) return;
            int fmt = b[at] & 0x1f, type = b[at + 1] & 0xff;
            int size = (((b[at + 2] & 0xff) << 8 | (b[at + 3] & 0xff)) + 1) * 4;
            if (at + size > length) return;
            if (type == 206 && (fmt == 1 || fmt == 4)) f.keyframe();
            if (type == 205 && fmt == 1 && size >= 16) {
                int ssrc = getInt(b, at + 8);
                for (int i = at + 12; i + 4 <= at + size; i += 4) {
                    int pid = (b[i] & 0xff) << 8 | (b[i + 1] & 0xff), blp = (b[i + 2] & 0xff) << 8 | (b[i + 3] & 0xff);
                    f.lost(ssrc, pid);
                    for (int bit = 0; bit < 16; bit++) if ((blp & (1 << bit)) != 0) f.lost(ssrc, (pid + bit + 1) & 0xffff);
                }
            }
            at += size;
        }
    }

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
