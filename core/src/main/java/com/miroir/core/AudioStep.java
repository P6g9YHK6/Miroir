package com.miroir.core;

/** A step of the audio composer: changes the sound before any codec, so every listener hears it. */
public interface AudioStep extends Step {
    /**
     * On the sound thread: changes {@code bytes} of PCM in {@code pcm}, in place, after the steps
     * before it. The format is Android's ({@link android.media.AudioFormat}'s encoding), interleaved.
     */
    void process(byte[] pcm, int bytes, int encoding, int rate, int channels);
}
