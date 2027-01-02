package com.miroir.sound;

import android.media.AudioFormat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PlaybackSoundTest {
    private static final AudioFormat FORMAT = new AudioFormat.Builder()
        .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();

    /** Without a screen capture there is nothing to record from. */
    @Test
    public void needsTheCapture() {
        PlaybackSound s = new PlaybackSound();
        assertNull(s.open(null, FORMAT, 4096));
        assertEquals("sound", s.id());
        assertFalse("not the microphone", s.microphone());
    }
}
