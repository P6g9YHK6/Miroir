package com.miroir;

import com.miroir.core.AudioClock;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class AudioClockTest {

    @Test
    public void theFirstReadStartsWhenItWasRecorded() {
        AudioClock c = new AudioClock(48_000);
        // 480 samples is 10 ms: read at 1 s, recorded from 0.99 s
        assertEquals(990_000, c.start(1_000_000, 480));
    }

    @Test
    public void readsThatComeLateOrEarlyAreCountedInSamples() {
        AudioClock c = new AudioClock(48_000);
        assertEquals(990_000, c.start(1_000_000, 480));
        // Returned 3 ms late, then 2 ms early: the sound still follows on without a gap
        assertEquals(1_000_000, c.start(1_013_000, 480));
        assertEquals(1_010_000, c.start(1_018_000, 480));
    }

    @Test
    public void afterAPauseItStartsAgainFromTheReadTime() {
        AudioClock c = new AudioClock(48_000);
        c.start(1_000_000, 480);
        // Two seconds without sound: counting on would put it 2 s behind the picture
        assertEquals(2_990_000, c.start(3_000_000, 480));
        assertEquals(3_000_000, c.start(3_010_000, 480));
    }

    @Test
    public void slowDriftIsCaughtOnceItPassesTheSlack() {
        AudioClock c = new AudioClock(44_100);
        c.start(1_000_000, 441);
        long t = 0;
        // The phone's sound clock running a little slow against nanoTime
        for (int i = 1; i <= 200; i++) t = c.start(1_000_000 + i * 10_600L, 441);
        long recorded = 1_000_000 + 200 * 10_600L - 10_000;
        assertEquals(true, Math.abs(t - recorded) <= AudioClock.SLACK_US);
    }
}
