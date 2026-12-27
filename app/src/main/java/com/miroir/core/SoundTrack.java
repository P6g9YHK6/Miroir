package com.miroir.core;

/** What an encoded sound is, for a container to describe it. */
public final class SoundTrack {
    /** "opus" or "aac". */
    public final String codec;
    public final int rate, channels;
    /** AAC's AudioSpecificConfig; null for Opus. */
    public final byte[] config;

    public SoundTrack(String codec, int rate, int channels, byte[] config) {
        this.codec = codec;
        this.rate = rate;
        this.channels = channels;
        this.config = config;
    }
}
