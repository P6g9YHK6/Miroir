package com.miroir;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/** A steady 440 Hz tone, played as media so the stream records it like any app's sound. */
final class Buzz {
    private static final int RATE = 48000;
    private static Thread thread;

    private Buzz() {}

    static synchronized void start() {
        if (thread != null) return;
        thread = new Thread(Buzz::play, "Buzz");
        thread.start();
    }

    static synchronized void stop() {
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private static void play() {
        short[] tenth = new short[RATE / 10];
        for (int i = 0; i < tenth.length; i++) tenth[i] = (short) (12000 * Math.sin(2 * Math.PI * 440 * i / RATE));
        AudioTrack track = new AudioTrack.Builder()
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(tenth.length * 2 * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build();
        try {
            track.play();
            while (!Thread.currentThread().isInterrupted()) track.write(tenth, 0, tenth.length);
            track.pause();
            track.flush();
        } catch (IllegalStateException ignored) {
            // No audio output on this device
        } finally {
            track.release();
        }
    }
}
