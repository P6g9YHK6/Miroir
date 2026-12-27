package com.miroir.core;

import android.media.AudioFormat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Two recordings of the same format played together: the phone's sound and the microphone. */
public final class SoundMix {
    private SoundMix() {}

    /** Adds {@code b} into {@code into}, sample by sample, over {@code bytes}; loud peaks are clipped, not wrapped. */
    public static void add(byte[] into, byte[] b, int bytes, int encoding) {
        if (encoding == AudioFormat.ENCODING_PCM_8BIT) {
            // Unsigned, silence at 128
            for (int i = 0; i < bytes; i++) {
                int s = (into[i] & 0xff) + (b[i] & 0xff) - 128;
                into[i] = (byte) Math.max(0, Math.min(255, s));
            }
        } else if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            ByteBuffer x = ByteBuffer.wrap(into).order(ByteOrder.LITTLE_ENDIAN), y = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i + 3 < bytes; i += 4) x.putFloat(i, Math.max(-1f, Math.min(1f, x.getFloat(i) + y.getFloat(i))));
        } else {
            for (int i = 0; i + 1 < bytes; i += 2) {
                int s = (short) ((into[i] & 0xff) | (into[i + 1] << 8)) + (short) ((b[i] & 0xff) | (b[i + 1] << 8));
                s = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, s));
                into[i] = (byte) s;
                into[i + 1] = (byte) (s >> 8);
            }
        }
    }
}
