package com.miroir.core;

/** Gets the H.264 encoder's output, frame by frame. */
public interface VideoListener {
    /** The encoder settled on its format: SPS and PPS without start codes. */
    void videoFormat(byte[] sps, byte[] pps, int width, int height);

    /**
     * Every frame in Annex B as soon as it's encoded, watched or not: a format holding one back
     * always has the newest. {@code frame} is the encoder's own buffer: it holds {@code length}
     * bytes and stays unchanged until two frames later, then is reused.
     */
    void videoFrame(byte[] frame, int length, long ptsUs, boolean key);

    /** The encoder woke from a rest: a frame held from before it would last the whole rest. */
    default void videoResumed() {}
}
