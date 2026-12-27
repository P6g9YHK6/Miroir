package com.miroir.core;

/**
 * Puts the sound on the picture's clock: microseconds of {@link System#nanoTime}, which the
 * screen's frames are stamped with. Within a stretch of sound the time is counted in samples, so
 * it never jitters; after a gap (a pause, a stall) or once it drifts too far, it starts again from
 * when the sound was read.
 */
public final class AudioClock {

    /** How far the counted time may drift from the read time before it is set again. */
    public static final long SLACK_US = 100_000;

    private final int rate;
    private boolean started;
    private long anchorUs, samples;

    public AudioClock(int rate) { this.rate = rate; }

    /**
     * When the first of {@code frames} samples per channel, just read at {@code nowUs}, was
     * recorded: the read returns once they're all there, so it was that long before.
     */
    public synchronized long start(long nowUs, long frames) {
        long recorded = nowUs - frames * 1_000_000L / rate;
        long counted = anchorUs + samples * 1_000_000L / rate;
        if (!started || Math.abs(recorded - counted) > SLACK_US) {
            started = true;
            anchorUs = recorded;
            samples = 0;
            counted = recorded;
        }
        samples += frames;
        return counted;
    }

    public static long nowUs() { return System.nanoTime() / 1000; }
}
