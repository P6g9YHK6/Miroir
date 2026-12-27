package com.miroir.mic;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;

import com.miroir.core.SoundSource;

/** The phone's microphone: the room, on any Android, with or without the screen capture. */
public final class MicSound implements SoundSource {
    @Override public String id() { return "mic"; }
    @Override public String label() { return "Microphone"; }

    // The caller holds RECORD_AUDIO
    @SuppressLint("MissingPermission")
    @Override
    public AudioRecord open(MediaProjection projection, AudioFormat format, int bufferBytes) {
        // CAMCORDER: tuned for filming a room, where MIC on some phones is tuned for calls
        return new AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferBytes)
            .build();
    }
}
