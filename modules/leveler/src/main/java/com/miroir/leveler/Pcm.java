package com.miroir.leveler;

import android.media.AudioFormat;

/** One sample of interleaved PCM, read and written in place as -1 to 1, with no buffer made. */
final class Pcm {
    private Pcm() {}

    static int size(int encoding) {
        return encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : encoding == AudioFormat.ENCODING_PCM_8BIT ? 1 : 2;
    }

    static float get(byte[] b, int i, int encoding) {
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT)
            return Float.intBitsToFloat((b[i] & 0xff) | (b[i + 1] & 0xff) << 8 | (b[i + 2] & 0xff) << 16 | b[i + 3] << 24);
        if (encoding == AudioFormat.ENCODING_PCM_8BIT) return ((b[i] & 0xff) - 128) / 128f;
        return (short) ((b[i] & 0xff) | (b[i + 1] << 8)) / 32768f;
    }

    static void put(byte[] b, int i, int encoding, float v) {
        v = Math.max(-1f, Math.min(1f, v));
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            int x = Float.floatToRawIntBits(v);
            b[i] = (byte) x; b[i + 1] = (byte) (x >> 8); b[i + 2] = (byte) (x >> 16); b[i + 3] = (byte) (x >> 24);
        } else if (encoding == AudioFormat.ENCODING_PCM_8BIT) {
            b[i] = (byte) (Math.min(127, Math.round(v * 128)) + 128);
        } else {
            int s = Math.min(Short.MAX_VALUE, Math.round(v * 32768));
            b[i] = (byte) s; b[i + 1] = (byte) (s >> 8);
        }
    }
}
