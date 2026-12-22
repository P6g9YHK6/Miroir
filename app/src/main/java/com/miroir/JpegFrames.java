package com.miroir;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * MJPEG frames in buffers that are used again once no viewer is sending them, so a stream at
 * 30 fps doesn't leave a new 100 KB array behind for the garbage collector every frame.
 * Taking and publishing happen under the caller's frame lock; viewers {@link Frame#acquire}
 * a frame under that lock too and {@link Frame#release} it when it's written.
 */
final class JpegFrames {

    /** One JPEG: {@link #data} holds {@link #length} bytes. Encoders write into it as a stream. */
    static final class Frame extends ByteArrayOutputStream {
        private final AtomicInteger users = new AtomicInteger();
        final boolean pooled;
        /** Set when published: a viewer tells a new frame from the one it sent by it. */
        long seq;

        Frame(int size, boolean pooled) {
            super(size);
            this.pooled = pooled;
        }

        /** A frame around bytes made elsewhere (a card, a test), never handed out again. */
        static Frame of(byte[] jpeg) {
            Frame f = new Frame(0, false);
            f.buf = jpeg;
            f.count = jpeg.length;
            return f;
        }

        byte[] data() { return buf; }
        int length() { return count; }
        void acquire() { users.incrementAndGet(); }
        void release() { users.decrementAndGet(); }
        boolean inUse() { return users.get() > 0; }

        /** A copy that stays as it is, for a snapshot. */
        byte[] copy() { return toByteArray(); }
    }

    private final Frame[] frames;
    private final int size;
    private int made;

    JpegFrames(int count, int size) {
        this.frames = new Frame[count];
        this.size = size;
    }

    /**
     * A frame to encode into, emptied: one no viewer is sending and that isn't {@code latest}.
     * With all of them busy (slow viewers), a new one that isn't kept. Call under the frame lock.
     */
    Frame take(Frame latest) {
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
