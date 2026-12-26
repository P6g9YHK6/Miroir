package com.miroir;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/**
 * Debug builds only: beeps for the device tests to capture, as emulators have no player.
 * adb shell am broadcast -n com.miroir.debug/com.miroir.TestTone --ei seconds 10
 */
public final class TestTone extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        int seconds = Math.max(1, Math.min(60, intent.getIntExtra("seconds", 10)));
        PendingResult done = goAsync();
        new Thread(() -> {
            try { play(seconds); } finally { done.finish(); }
        }, "TestTone").start();
    }

    private static void play(int seconds) {
        int rate = 48000;
        short[] second = new short[rate];
        // 440 Hz, on for 0.3 s of each second, at half scale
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
