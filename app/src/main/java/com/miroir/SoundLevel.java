package com.miroir;

import android.media.AudioFormat;

/**
 * The source's loudest sample since last asked, as recorded, before the Audio composer. Measured
 * only while the Sound page shows it: otherwise the recording pays nothing.
 */
final class SoundLevel {
    /** Set by the page while its meter shows */
    static volatile boolean wanted;
    private static final java.util.concurrent.atomic.AtomicInteger peak = new java.util.concurrent.atomic.AtomicInteger();

    private SoundLevel() {}

    /** From the recording thread. */
    static void add(byte[] pcm, int bytes, int encoding) {
        int p = peak(pcm, bytes, encoding), was;
        while ((was = peak.get()) < p && !peak.compareAndSet(was, p)) { /* another block raced in: again */ }
    }

    /** The peak since the last take, 0 to 1000 of full scale, and starts again. */
    static int take() { return peak.getAndSet(0); }

    /** 0 to 1000 of full scale. */
    static int peak(byte[] pcm, int bytes, int encoding) {
        int max = 0;
        if (encoding == AudioFormat.ENCODING_PCM_8BIT) {
            for (int i = 0; i < bytes; i++) max = Math.max(max, Math.abs((pcm[i] & 0xff) - 128));
            return Math.min(1000, max * 1000 / 128);
        }
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            float f = 0;
            for (int i = 0; i + 3 < bytes; i += 4) {
                int b = (pcm[i] & 0xff) | (pcm[i + 1] & 0xff) << 8 | (pcm[i + 2] & 0xff) << 16 | pcm[i + 3] << 24;
                f = Math.max(f, Math.abs(Float.intBitsToFloat(b)));
            }
            return Math.min(1000, Math.round(f * 1000));
        }
        for (int i = 0; i + 1 < bytes; i += 2) max = Math.max(max, Math.abs((short) ((pcm[i] & 0xff) | pcm[i + 1] << 8)));
        return Math.min(1000, max * 1000 / 32768);
    }

    /** A peak as the meter shows it: decibels from -60 to 0 over 0 to 1000. */
    static int meter(int peak) {
        if (peak <= 0) return 0;
        double db = 20 * Math.log10(peak / 1000.0);
        return (int) Math.max(0, Math.min(1000, Math.round((db + 60) / 60 * 1000)));
    }
}
