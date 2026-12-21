package com.miroir;

/**
 * What the stream actually uses when it adjusts to its viewers: quality, size (a share of the
 * screen) and frame rate. Every viewer gets the same encoder's output, so it follows whoever has
 * it hardest. What it lowers first depends on who that is:
 * <ul>
 * <li>the phone, when encoding takes nearly all its time: frames first, then pixels, as
 *     quality barely changes the work;</li>
 * <li>a viewer that misses frames: quality first, then size, then frames, as the other viewers
 *     aren't the problem.</li>
 * </ul>
 * One change per look. It comes back in the reverse order once everyone keeps up, the size last
 * and slowest, as only the size rebuilds the capture. Never above what the settings say, and a
 * locked value never moves.
 */
final class AutoQuality {

    /** What {@link #step} changed, and what {@link #setLimits} locks. */
    static final int QUALITY = 1, SIZE = 2, FPS = 4;

    static final int FLOOR = 20;
    /** The smallest share of the screen it goes down to, in percent. */
    static final int SIZE_FLOOR = 50;
    /** The fewest frames it goes down to: half the setting, and not under this. */
    static final int FPS_FLOOR = 10;
    /** Under this share of the frames, a viewer is falling behind. */
    static final float BEHIND = .8f;
    /** At or over this share, everyone keeps up. */
    static final float KEEPING_UP = .95f;
    static final float BUSY = .9f, IDLE = .7f;
    /** Calm looks in a row before it tries a little more quality or frames. */
    static final int CALM_NEEDED = 3;
    /** Calm looks in a row before the size goes back up: about half a minute. */
    static final int CALM_FOR_SIZE = 15;
    /** Looks to let a new size settle before judging it. */
    static final int COOLDOWN = 5;
    static final int STEP_UP = 5;

    private int maxQuality, maxPercent, maxFps, locked;
    private int quality, percent, fps;
    private int calm, cooldown;

    AutoQuality(int quality, int percent, int fps) {
        setLimits(quality, percent, fps, 0);
        reset();
    }

    int quality() { return quality; }
    int percent() { return percent; }
    int fps()     { return fps; }

    /**
     * The settings, and what's {@code locked} ({@link #QUALITY}, {@link #SIZE}, {@link #FPS}).
     * Nothing stays above a setting; a locked value is the setting itself. A setting raised is
     * climbed back to slowly, as after a drop.
     */
    void setLimits(int quality, int percent, int fps, int locked) {
        maxQuality = quality;
        maxPercent = percent;
        maxFps = fps;
        this.locked = locked;
        this.quality = clamp(this.quality == 0 ? quality : this.quality, qualityFloor(), quality, QUALITY);
        this.percent = clamp(this.percent == 0 ? percent : this.percent, percentFloor(), percent, SIZE);
        this.fps = clamp(this.fps == 0 ? fps : this.fps, fpsFloor(), fps, FPS);
        calm = 0;
    }

    /** Starts over at the settings, for a new stream. */
    void reset() {
        quality = maxQuality;
        percent = maxPercent;
        fps = maxFps;
        calm = 0;
        cooldown = 0;
    }

    /** Whether nothing is left that it can change. */
    boolean allLocked() {
        return qualityFloor() >= maxQuality && percentFloor() >= maxPercent && fpsFloor() >= maxFps;
    }

    /**
     * One look, every couple of seconds. {@code delivered} is the smallest share of the new frames
     * one viewer got (0 to 1), or negative when there were no new frames to judge by, as with a
     * still screen. {@code load} is the share of the time the phone spent encoding.
     * Returns what changed, as {@link #QUALITY}, {@link #SIZE} and {@link #FPS} bits.
     */
    int step(float delivered, float load) {
        int changed = 0;
        boolean noFrames = delivered < 0;
        if (load > BUSY) {
            calm = 0;
            changed = lowerFps() ? FPS : lowerSize() ? SIZE : lowerQuality() ? QUALITY : 0;
        } else if (!noFrames && delivered < BEHIND) {
            calm = 0;
            changed = lowerQuality() ? QUALITY : lowerSize() ? SIZE : lowerFps() ? FPS : 0;
        } else if (!noFrames && delivered >= KEEPING_UP && load < IDLE) {
            calm++;
            changed = raiseFps() ? FPS : raiseQuality() ? QUALITY : raiseSize() ? SIZE : 0;
            if (changed != 0) calm = 0;
        } else {
            calm = 0;
        }
        if (cooldown > 0) cooldown--;
        return changed;
    }

    private boolean lowerQuality() {
        int to = Math.max(qualityFloor(), Math.min(quality - 1, Math.round(quality * .8f)));
        if (to >= quality) return false;
        quality = to;
        return true;
    }

    private boolean lowerSize() {
        if (cooldown > 0) return false;
        int to = Math.max(percentFloor(), percent > 75 ? 75 : percent > SIZE_FLOOR ? SIZE_FLOOR : percent);
        if (to >= percent) return false;
        percent = to;
        cooldown = COOLDOWN;
        return true;
    }

    private boolean lowerFps() {
        int to = Math.max(fpsFloor(), Math.min(fps - 1, Math.round(fps * .75f)));
        if (to >= fps) return false;
        fps = to;
        return true;
    }

    private boolean raiseFps() {
        if (fps >= maxFps || calm < CALM_NEEDED) return false;
        fps = Math.min(maxFps, fps + Math.max(2, maxFps / 10));
        return true;
    }

    private boolean raiseQuality() {
        if (quality >= maxQuality || calm < CALM_NEEDED) return false;
        quality = Math.min(maxQuality, quality + STEP_UP);
        return true;
    }

    private boolean raiseSize() {
        if (percent >= maxPercent || calm < CALM_FOR_SIZE || cooldown > 0) return false;
        percent = Math.min(maxPercent, percent < SIZE_FLOOR ? SIZE_FLOOR : percent < 75 ? 75 : 100);
        cooldown = COOLDOWN;
        return true;
    }

    private int qualityFloor() { return (locked & QUALITY) != 0 ? maxQuality : Math.min(FLOOR, maxQuality); }
    private int percentFloor() { return (locked & SIZE) != 0 ? maxPercent : Math.min(SIZE_FLOOR, maxPercent); }
    private int fpsFloor()     { return (locked & FPS) != 0 ? maxFps : Math.min(maxFps, Math.max(FPS_FLOOR, (maxFps + 1) / 2)); }

    private int clamp(int v, int floor, int max, int bit) {
        return (locked & bit) != 0 ? max : Math.max(floor, Math.min(max, v));
    }
}
