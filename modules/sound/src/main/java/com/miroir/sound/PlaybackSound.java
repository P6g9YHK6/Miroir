package com.miroir.sound;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.os.Build;

import com.miroir.core.SoundSource;

/** What the phone plays (media, games), recorded through the screen capture. Android 10 and up. */
public final class PlaybackSound implements SoundSource {
    @Override public String id() { return "sound"; }
    @Override public String label() { return "Sound"; }

    // The caller holds RECORD_AUDIO
    @SuppressLint("MissingPermission")
    @Override
    public AudioRecord open(MediaProjection projection, AudioFormat format, int bufferBytes) {
        if (projection == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null;
        AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build();
        return new AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(config)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferBytes)
            .build();
    }
}
