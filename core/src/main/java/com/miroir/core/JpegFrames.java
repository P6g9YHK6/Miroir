package com.miroir.core;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * MJPEG frames in buffers that are used again once no viewer is sending them, so a stream at
 * 30 fps doesn't leave a new 100 KB array behind for the garbage collector every frame.
 * Taking and publishing happen under the caller's frame lock; viewers {@link Frame#acquire}
 * a frame under that lock too and {@link Frame#release} it when it's written.
 */
public final class JpegFrames {

    /** One JPEG: {@link #data} holds {@link #length} bytes. Encoders write into it as a stream. */
    public static final class Frame extends ByteArrayOutputStream {
        private final AtomicInteger users = new AtomicInteger();
        public final boolean pooled;
        /** Set when published: a viewer tells a new frame from the one it sent by it. */
        public long seq;

        public Frame(int size, boolean pooled) {
            super(size);
            this.pooled = pooled;
        }

        /** A frame around bytes made elsewhere (a card, a test), never handed out again. */
        public static Frame of(byte[] jpeg) {
            Frame f = new Frame(0, false);
            f.buf = jpeg;
            f.count = jpeg.length;
            return f;
        }

        public byte[] data() { return buf; }
        public int length() { return count; }
        public void acquire() { users.incrementAndGet(); }
        public void release() { users.decrementAndGet(); }
        public boolean inUse() { return users.get() > 0; }

        /** A copy that stays as it is, for a snapshot. */
        public byte[] copy() { return toByteArray(); }
    }

    private final Frame[] frames;
    private final int size;
    private int made;

    public JpegFrames(int count, int size) {
        this.frames = new Frame[count];
        this.size = size;
    }

    /**
     * A frame to encode into, emptied: one no viewer is sending and that isn't {@code latest}.
     * With all of them busy (slow viewers), a new one that isn't kept. Call under the frame lock.
     */
    public Frame take(Frame latest) {
        for (int i = 0; i < made; i++) {
            Frame f = frames[i];
            if (f != latest && !f.inUse()) {
                f.reset();
                return f;
            }
        }
        if (made < frames.length) return frames[made++] = new Frame(size, true);
        return new Frame(size, false);
    }
}
