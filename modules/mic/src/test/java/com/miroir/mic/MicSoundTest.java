package com.miroir.mic;

import android.media.AudioFormat;

import com.miroir.core.AudioStep;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertTrue;

public class MicSoundTest {
    private static byte[] pcm16(int... s) {
        byte[] b = new byte[s.length * 2];
        for (int i = 0; i < s.length; i++) { b[i * 2] = (byte) s[i]; b[i * 2 + 1] = (byte) (s[i] >> 8); }
        return b;
    }

    /** The microphone's block is added in at its level, once: a block it didn't get adds nothing. */
    @Test
    public void addsTheMicrophoneInAtItsLevel() {
        AudioStep m = new MicSound().step();
        assertTrue(m.takesMic());
        m.set("50");
        byte[] mic = pcm16(2000, -2000), sound = pcm16(100, 100);
        m.mic(mic, mic.length);
        m.process(sound, sound.length, AudioFormat.ENCODING_PCM_16BIT, 48000, 2);
        assertArrayEquals(pcm16(1100, -900), sound);
        m.process(sound, sound.length, AudioFormat.ENCODING_PCM_16BIT, 48000, 2);
        assertArrayEquals(pcm16(1100, -900), sound);
    }
}
