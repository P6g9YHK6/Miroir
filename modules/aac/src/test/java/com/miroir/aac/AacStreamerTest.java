package com.miroir.aac;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class AacStreamerTest {

    @Test
    public void configNamesLcTheRateAndTheChannels() {
        // The bytes Android's own AAC encoder hands over as csd-0
        assertArrayEquals(new byte[]{0x11, (byte) 0x90}, AacStreamer.config(48_000, 2));
        assertArrayEquals(new byte[]{0x12, 0x10}, AacStreamer.config(44_100, 2));
        assertArrayEquals(new byte[]{0x11, (byte) 0x88}, AacStreamer.config(48_000, 1));
    }

    @Test
    public void framesFollowWhenTheSoundWasRecorded() {
        AacStreamer aac = new AacStreamer(48_000, 2, (t, p, n, us) -> {});
        aac.queued(new long[][]{{1_000_000, 2048}, {9_000_000, 1024}});
        assertEquals(1_000_000, aac.take(1024));
        assertEquals(1_021_333, aac.take(1024));
        assertEquals(9_000_000, aac.take(1024));
        assertEquals("aac", aac.track().codec);
    }
}
