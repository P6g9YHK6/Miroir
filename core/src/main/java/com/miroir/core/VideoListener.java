package com.miroir.core;

/** Gets the picture encoder's output, frame by frame. */
public interface VideoListener {
    /** An H.264 encoder settled on its format: SPS and PPS without start codes. */
    default void videoFormat(byte[] sps, byte[] pps, int width, int height) {}

    /**
     * Whether it takes a picture encoded in {@code codec} ("h264", "h265"): the frames and format
     * of any other never reach it.
     */
    default boolean takes(String codec) { return CodecConfig.H264.equals(codec); }

    /** The encoder settled on its format, whatever its codec; an H.264 one goes on to {@link #videoFormat}. */
    default void videoConfig(CodecConfig config, int width, int height) {
        if (config.isH264()) videoFormat(config.get(0), config.get(1), width, height);
    }

    /**
     * Every frame in Annex B as soon as it's encoded, watched or not: a format holding one back
     * always has the newest. {@code frame} is the encoder's own buffer: it holds {@code length}
     * bytes and stays unchanged until two frames later, then is reused.
     */
    void videoFrame(byte[] frame, int length, long ptsUs, boolean key);

    /** The encoder woke from a rest: a frame held from before it would last the whole rest. */
    default void videoResumed() {}

    /**
     * The encoder stopped and a new one takes over at once (the phone turned, the size changed):
     * its {@link #videoFormat} comes next, then a keyframe. Viewers stay; nothing of the old one follows.
     */
    default void videoReplaced() {}
}
