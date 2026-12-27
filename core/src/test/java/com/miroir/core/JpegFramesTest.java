package com.miroir.core;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class JpegFramesTest {

    @Test public void buffersAreUsedAgainOnceFree() {
        JpegFrames pool = new JpegFrames(3, 16);
        JpegFrames.Frame a = pool.take(null), b = pool.take(a);
        assertNotSame(a, b);
        // a is no longer the newest and nobody sends it: it's the one used next
        assertSame(a, pool.take(b));
    }

    @Test public void neverTheNewestNorOneBeingSent() {
        JpegFrames pool = new JpegFrames(3, 16);
        JpegFrames.Frame a = pool.take(null), b = pool.take(a), c = pool.take(b);
        a.acquire();
        // a is being sent, c is the newest: only b is free
        assertSame(b, pool.take(c));
        a.release();
        assertSame(a, pool.take(b));
    }

    @Test public void allBusyGivesAFrameThatIsntKept() {
        JpegFrames pool = new JpegFrames(2, 16);
        JpegFrames.Frame a = pool.take(null), b = pool.take(a);
        a.acquire();
        JpegFrames.Frame extra = pool.take(b);
        assertFalse(extra.pooled);
        assertTrue(a.pooled && b.pooled);
        // Once a is free again, the pool has it, not the extra one
        a.release();
        assertSame(a, pool.take(b));
    }

    @Test public void takenFramesStartEmptyAndCopiesStay() {
        JpegFrames pool = new JpegFrames(2, 4);
        JpegFrames.Frame a = pool.take(null);
        a.write(new byte[]{1, 2, 3, 4, 5, 6}, 0, 6);
        byte[] copy = a.copy();
        pool.take(a);
        JpegFrames.Frame again = pool.take(pool.take(null));
        assertEquals(0, again.length());
        assertEquals(6, copy.length);
        assertEquals(6, copy[5]);
    }

    @Test public void wrappedBytesAreNotCopied() {
        byte[] card = {9, 8, 7};
        JpegFrames.Frame f = JpegFrames.Frame.of(card);
        assertSame(card, f.data());
        assertEquals(3, f.length());
        assertFalse(f.pooled);
    }
}
