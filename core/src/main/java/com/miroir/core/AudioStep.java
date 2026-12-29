package com.miroir.core;

/** A step of the audio composer: changes the sound before any codec, so every listener hears it. */
public interface AudioStep extends Step {
    /**
     * On the sound thread: changes {@code bytes} of PCM in {@code pcm}, in place, after the steps
     * before it. The format is Android's ({@link android.media.AudioFormat}'s encoding), interleaved.
     */
    void process(byte[] pcm, int bytes, int encoding, int rate, int channels);

    /** It adds the microphone in: {@link #mic} gets what the microphone recorded for each block, before {@link #process}. */
    default boolean takesMic() { return false; }

    default void mic(byte[] pcm, int bytes) {}

    /** It silences everything before it (a volume at 0): what's before it needn't be recorded at all. */
    default boolean silences() { return false; }
}
