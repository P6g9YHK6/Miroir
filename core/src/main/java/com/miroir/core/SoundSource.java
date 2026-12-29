package com.miroir.core;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;

/** Where the stream's sound comes from. */
public interface SoundSource extends Module {
    /**
     * A recorder for {@code format}, not started yet. {@code projection} is the screen capture,
     * null with the camera alone. Null when this source can't record now.
     */
    AudioRecord open(MediaProjection projection, AudioFormat format, int bufferBytes);

    /** True for the microphone, false for what the phone plays. */
    default boolean microphone() { return false; }
}
