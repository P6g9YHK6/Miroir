package com.miroir.core;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FrameDelayTest {

    private static final class Emitted {
        final byte[] frame; final long pts, duration; final boolean key;
        Emitted(byte[] frame, long pts, long duration, boolean key) {
            this.frame = frame; this.pts = pts; this.duration = duration; this.key = key;
        }
    }

    private final List<Emitted> out = new ArrayList<>();
    private final FrameDelay delay = new FrameDelay();

    private void offer(int id, long ptsUs, boolean key) {
        delay.offer(new byte[]{(byte) id}, 1, ptsUs, key, (f, n, p, d, k) -> out.add(new Emitted(f, p, d, k)));
    }

    @Test
    public void framesWaitForTheNextOne() {
        offer(1, 0, true);
        assertTrue(out.isEmpty());
        offer(2, 40_000, false);
        assertEquals(1, out.size());
        assertArrayEquals(new byte[]{1}, out.get(0).frame);
    }

    @Test
    public void durationsAreTheRealGaps() {
        // A static screen: frames 100 ms apart (repeats), then a burst 3 ms apart
        offer(1, 0, true);
        offer(2, 100_000, false);
        offer(3, 103_000, false);
        offer(4, 143_000, false);
        assertEquals(3, out.size());
        assertEquals(100_000, out.get(0).duration);
        assertEquals(3_000, out.get(1).duration);
        assertEquals(40_000, out.get(2).duration);
        // Contiguous: each frame ends where the next starts, so the browser's timeline has no holes
        for (int i = 0; i + 1 < out.size(); i++) {
            assertEquals(out.get(i).pts + out.get(i).duration, out.get(i + 1).pts);
        }
    }

    @Test
    public void keyframeFlagStaysWithItsFrame() {
        offer(1, 0, true);
        offer(2, 40_000, false);
        offer(3, 80_000, true);
        offer(4, 120_000, false);
        assertTrue(out.get(0).key);
        assertEquals(false, out.get(1).key);
        assertTrue(out.get(2).key);
    }

    @Test
    public void equalTimestampsStillGetADuration() {
        offer(1, 50_000, true);
        offer(2, 50_000, false);
        assertEquals(1_000, out.get(0).duration);
    }

    @Test
    public void aFrameFromBeforeARestIsDropped() {
        offer(1, 0, true);
        // Nobody watched for 50 s; the encoder wakes with a keyframe
        delay.clear();
        offer(2, 50_000_000, true);
        offer(3, 50_040_000, false);
        assertEquals(1, out.size());
        assertArrayEquals(new byte[]{2}, out.get(0).frame);
        assertEquals(40_000, out.get(0).duration);
    }

    @Test
    public void aFrameHeldWhileNobodyWatchedLastsAtMostAFrame() {
        // Held alone, then the capture rests 2.3 s; the first viewer's frame comes after it
        delay.offer(new byte[]{1}, 1, 0, true, true, (f, len, pts, d, k) -> out.add(new Emitted(f, pts, d, k)));
        delay.offer(new byte[]{2}, 1, 2_300_000, false, false, (f, len, pts, d, k) -> out.add(new Emitted(f, pts, d, k)));
        assertEquals(FrameDelay.ALONE_MOST_US, out.get(0).duration);
        assertEquals(2_300_000 - FrameDelay.ALONE_MOST_US, out.get(0).pts);
    }
}
