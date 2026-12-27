package com.miroir.core;

/** Gets encoded sound, packet by packet. */
public interface SoundListener {
    /** {@code packet} holds {@code samples} samples from {@code ptsUs} on; it's a copy to keep. */
    void soundPacket(SoundTrack track, byte[] packet, int samples, long ptsUs);

    /** The encoder of {@code codec} stopped: what was made with its track is over. */
    default void soundEnded(String codec) {}
}
