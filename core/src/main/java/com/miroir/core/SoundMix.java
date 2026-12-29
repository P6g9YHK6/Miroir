package com.miroir.core;

import android.media.AudioFormat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Recordings of the same format played together (the phone's sound and the microphone), louder or quieter. */
public final class SoundMix {
    private SoundMix() {}

    /** Adds {@code b} into {@code into}, sample by sample, over {@code bytes}; loud peaks are clipped, not wrapped. */
    public static void add(byte[] into, byte[] b, int bytes, int encoding) {
        add(into, b, bytes, encoding, 1f);
    }

    /** As {@link #add(byte[], byte[], int, int)}, with {@code b} first made {@code gain} times as loud. */
    public static void add(byte[] into, byte[] b, int bytes, int encoding, float gain) {
        if (encoding == AudioFormat.ENCODING_PCM_8BIT) {
            // Unsigned, silence at 128
            for (int i = 0; i < bytes; i++) {
                int s = (into[i] & 0xff) + Math.round(((b[i] & 0xff) - 128) * gain);
                into[i] = (byte) Math.max(0, Math.min(255, s));
            }
        } else if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            ByteBuffer x = ByteBuffer.wrap(into).order(ByteOrder.LITTLE_ENDIAN), y = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i + 3 < bytes; i += 4) x.putFloat(i, Math.max(-1f, Math.min(1f, x.getFloat(i) + y.getFloat(i) * gain)));
        } else {
            for (int i = 0; i + 1 < bytes; i += 2) {
                int s = (short) ((into[i] & 0xff) | (into[i + 1] << 8)) + Math.round((short) ((b[i] & 0xff) | (b[i + 1] << 8)) * gain);
                s = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, s));
                into[i] = (byte) s;
                into[i + 1] = (byte) (s >> 8);
            }
        }
    }

    /** Makes {@code pcm} {@code gain} times as loud, in place; loud peaks are clipped. */
    public static void gain(byte[] pcm, int bytes, int encoding, float gain) {
        if (gain == 1f) return;
        if (encoding == AudioFormat.ENCODING_PCM_8BIT) {
            for (int i = 0; i < bytes; i++) pcm[i] = (byte) Math.max(0, Math.min(255, 128 + Math.round(((pcm[i] & 0xff) - 128) * gain)));
        } else if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            ByteBuffer x = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i + 3 < bytes; i += 4) x.putFloat(i, Math.max(-1f, Math.min(1f, x.getFloat(i) * gain)));
        } else {
            for (int i = 0; i + 1 < bytes; i += 2) {
                int s = Math.round((short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8)) * gain);
                s = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, s));
                pcm[i] = (byte) s;
                pcm[i + 1] = (byte) (s >> 8);
            }
        }
    }

    /** Silence over {@code bytes}: 128 for 8-bit sound, 0 otherwise. */
    public static void silence(byte[] pcm, int bytes, int encoding) {
        java.util.Arrays.fill(pcm, 0, bytes, encoding == AudioFormat.ENCODING_PCM_8BIT ? (byte) 128 : 0);
    }
}
