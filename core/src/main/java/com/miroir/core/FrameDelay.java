package com.miroir.core;

/** Holds each frame until the next one arrives, then emits it with the real gap as its duration. */
public final class FrameDelay {
    /** {@code frame} holds {@code length} bytes, and only until emit returns. */
    public interface Out { void emit(byte[] frame, int length, long ptsUs, long durationUs, boolean key); }

    private byte[] held;
    private int heldLength;
    private long heldPts;
    private boolean heldKey, heldAlone;
    /** The most a frame held while nobody watched lasts: a new viewer's first picture, not a rest's. */
    static final long ALONE_MOST_US = 100_000;

    /** Keeps {@code frame}, unchanged, until the next offer: the caller mustn't write into it before. */
    public void offer(byte[] frame, int length, long ptsUs, boolean key, Out out) { offer(frame, length, ptsUs, key, false, out); }

    /**
     * As above; {@code alone}: nobody watches now. Such a frame may wait a long time (the capture
     * rests), so when it goes out it's moved up to just before the next one: the first viewer
     * after a rest gets no picture lasting the whole rest.
     */
    public void offer(byte[] frame, int length, long ptsUs, boolean key, boolean alone, Out out) {
        if (held != null) {
            long pts = heldPts, duration = ptsUs - heldPts;
            if (heldAlone && duration > ALONE_MOST_US) {
                duration = ALONE_MOST_US;
                pts = ptsUs - duration;
            }
            // 1 ms floor: a zero duration would make the browser drop the frame
            out.emit(held, heldLength, pts, Math.max(1000, duration), heldKey);
        }
        held = frame;
        heldLength = length;
        heldPts = ptsUs;
        heldKey = key;
        heldAlone = alone;
    }

    /** Forgets the held frame without emitting it. */
    public void clear() { held = null; }
}
