package com.miroir;

/**
 * Picks the quality the stream actually uses when it adjusts to its viewers. Every viewer gets
 * the same encoder's output, so it follows whoever has it hardest: a viewer that misses frames,
 * or the phone when encoding takes up nearly all its time. It drops quickly and comes back slowly,
 * never above what the slider says.
 */
final class AutoQuality {

    static final int FLOOR = 20;
    /** Under this share of the frames, a viewer is falling behind. */
    static final float BEHIND = .8f;
    /** At or over this share, everyone keeps up. */
    static final float KEEPING_UP = .95f;
    static final float BUSY = .9f, IDLE = .7f;
    /** Calm looks in a row before it tries a little more. */
    static final int CALM_NEEDED = 3;
    static final int STEP_UP = 5;

    private int ceiling;
    private int now;
    private int calm;

    AutoQuality(int ceiling) {
        this.ceiling = ceiling;
        this.now = ceiling;
    }

    int now() { return now; }

    /** The slider moved: never above it, and back up to it if it went down and up again. */
    void setCeiling(int ceiling) {
        this.ceiling = ceiling;
        now = Math.min(now, ceiling);
        calm = 0;
    }

    /** Starts over at the slider, for a new stream. */
    void reset() {
        now = ceiling;
        calm = 0;
    }

    /**
     * One look, every couple of seconds. {@code delivered} is the smallest share of the new frames
     * one viewer got (0 to 1), or negative when there were no new frames to judge by, as with a
     * still screen. {@code load} is the share of the time the phone spent encoding.
     * Returns whether the quality changed.
     */
    boolean step(float delivered, float load) {
        int before = now;
        boolean noFrames = delivered < 0;
        if ((!noFrames && delivered < BEHIND) || load > BUSY) {
            now = Math.max(Math.min(FLOOR, ceiling), Math.min(now - 1, Math.round(now * .8f)));
            calm = 0;
        } else if (!noFrames && delivered >= KEEPING_UP && load < IDLE) {
            if (++calm >= CALM_NEEDED) {
                now = Math.min(ceiling, now + STEP_UP);
                calm = 0;
            }
        } else {
            calm = 0;
        }
        return now != before;
    }
}
