package com.miroir.mp4;

/** Holds each frame until the next one arrives, then emits it with the real gap as its duration. */
public final class FrameDelay {
    /** {@code frame} holds {@code length} bytes, and only until emit returns. */
    public interface Out { void emit(byte[] frame, int length, long ptsUs, long durationUs, boolean key); }

    private byte[] held;
    private int heldLength;
    private long heldPts;
    private boolean heldKey;

    /** Keeps {@code frame}, unchanged, until the next offer: the caller mustn't write into it before. */
    public void offer(byte[] frame, int length, long ptsUs, boolean key, Out out) {
        // 1 ms floor: a zero duration would make the browser drop the frame
        if (held != null) out.emit(held, heldLength, heldPts, Math.max(1000, ptsUs - heldPts), heldKey);
        held = frame;
        heldLength = length;
        heldPts = ptsUs;
        heldKey = key;
    }

    /** Forgets the held frame without emitting it. */
    public void clear() { held = null; }
}
