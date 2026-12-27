package com.miroir.core;

/** Something that changes the sound as it's streamed, before any codec: every listener hears it. */
public interface SoundMod extends Module {
    /** Its setting, as the app keeps it and adb sends it; "off" or empty turns it off. */
    void set(String value);

    boolean on();

    /**
     * On the sound thread: changes {@code bytes} of PCM in {@code pcm}, in place. The format is
     * Android's ({@link android.media.AudioFormat}'s encoding), interleaved channels.
     */
    void process(byte[] pcm, int bytes, int encoding, int rate, int channels);
}
