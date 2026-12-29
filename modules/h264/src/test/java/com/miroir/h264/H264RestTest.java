package com.miroir.h264;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class H264RestTest {
    // Rested from 100 s to 104.6 s on the frames' clock
    private static final long FROM = 100_000_000, TO = 104_600_000;

    @Test
    public void aFrameFromBeforeTheRestGoes() {
        assertTrue(H264Streamer.fromBeforeRest(FROM - 40_000, FROM, TO, 50));
    }

    @Test
    public void aFrameFromAfterTheWakeStays() {
        assertFalse(H264Streamer.fromBeforeRest(TO + 10_000, FROM, TO, 50));
    }

    @Test
    public void longAfterTheWakeNothingGoes() {
        assertFalse(H264Streamer.fromBeforeRest(FROM - 40_000, FROM, TO, 1500));
    }

    @Test
    public void anEncoderOnAnotherClockLosesNothing() {
        assertFalse(H264Streamer.fromBeforeRest(5_000_000, FROM, TO, 50));
    }

    @Test
    public void beforeAnyRestNothingGoes() {
        assertFalse(H264Streamer.fromBeforeRest(FROM, 0, 0, 50));
    }
}
