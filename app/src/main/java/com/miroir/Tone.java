package com.miroir;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/** Beeps played as media: 440 Hz for 0.3 s of each second, to check that sound is captured. */
final class Tone {
    private static final java.util.concurrent.atomic.AtomicBoolean playing = new java.util.concurrent.atomic.AtomicBoolean();

    private Tone() {}

    /** On a thread of its own; a tap while it plays is ignored. */
    static void start(int seconds) {
        if (!playing.compareAndSet(false, true)) return;
        new Thread(() -> {
            try { play(seconds); } catch (RuntimeException ignored) {
                // No audio output on this device: nothing to hear
            } finally { playing.set(false); }
        }, "Tone").start();
    }

    static void play(int seconds) {
        int rate = 48000;
        short[] second = new short[rate];
        // At half scale
        for (int i = 0; i < rate * 3 / 10; i++) second[i] = (short) (16000 * Math.sin(2 * Math.PI * 440 * i / rate));
        AudioTrack track = new AudioTrack.Builder()
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(rate * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build();
        try {
            track.play();
            for (int s = 0; s < seconds; s++) track.write(second, 0, second.length);
            track.stop();
        } finally {
            track.release();
        }
    }
}
