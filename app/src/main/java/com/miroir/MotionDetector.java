package com.miroir;

/**
 * Tells movement from a still picture in small grey copies of the stream (a few times a second).
 * Each copy is compared with a background that takes in what stays put within a second or two; a change in the light of the whole
 * picture (the camera adjusting its exposure) is taken out first. Motion starts after two
 * changed copies in a row and ends once nothing moved for the hold time.
 */
final class MotionDetector {

    /** How far a pixel must differ from the background, out of 255, to count as changed. */
    static final int PIXEL_STEP = 24;
    /**
     * How quickly the background takes in a change that stays, in ms: something left in a new place
     * is movement for about two of these, however often copies come (a still screen sends few).
     */
    static final float FOLLOW_MS = 1000;

    private float[] background;
    private int width, height;
    private int hitsInARow;
    private long lastHitMs, lastCopyMs;
    private boolean motion;
    private float level;

    private volatile int sensitivity = 50;
    private volatile long holdMs = 5_000;

    /** 1 (only large movements) to 100 (the smallest ones). Applies from the next copy. */
    void setSensitivity(int s) { sensitivity = Math.max(1, Math.min(100, s)); }

    void setHoldMs(long ms) { holdMs = Math.max(0, ms); }

    /** The share of the picture that must change for movement at sensitivity {@code s}. */
    static float threshold(int s) {
        float f = (100 - Math.max(1, Math.min(100, s))) / 99f;
        return .002f + .3f * f * f;
    }

    float threshold() { return threshold(sensitivity); }

    /** The share of the picture that changed in the last copy. */
    float level() { return level; }

    boolean motion() { return motion; }

    /** Forgets the background, after a new picture size or source. */
    synchronized void reset() {
        background = null;
        hitsInARow = 0;
        level = 0;
    }

    /**
     * Takes a new copy, {@code luma} holding one byte of brightness per pixel, row by row.
     * Returns true when motion started or ended.
     */
    synchronized boolean update(byte[] luma, int w, int h, long nowMs) {
        int n = w * h;
        if (background == null || w != width || h != height) {
            width = w;
            height = h;
            background = new float[n];
            for (int i = 0; i < n; i++) background[i] = luma[i] & 0xff;
            lastCopyMs = nowMs;
            level = 0;
            return check(nowMs);
        }
        double drift = 0;
        for (int i = 0; i < n; i++) drift += (luma[i] & 0xff) - background[i];
        float shift = (float) (drift / n);
        float follow = (float) (1 - Math.exp(-Math.max(0, nowMs - lastCopyMs) / FOLLOW_MS));
        lastCopyMs = nowMs;
        int changed = 0;
        for (int i = 0; i < n; i++) {
            float v = (luma[i] & 0xff) - shift;
            if (Math.abs(v - background[i]) > PIXEL_STEP) changed++;
            background[i] += (v - background[i]) * follow;
        }
        level = changed / (float) n;
        if (level >= threshold()) {
            hitsInARow++;
            if (hitsInARow >= 2) {
                lastHitMs = nowMs;
                if (!motion) {
                    motion = true;
                    return true;
                }
            }
        } else {
            hitsInARow = 0;
        }
        return check(nowMs);
    }

    /** Ends motion once the hold time passed without movement. Returns true when it ended. */
    synchronized boolean check(long nowMs) {
        if (motion && nowMs - lastHitMs >= holdMs) {
            motion = false;
            return true;
        }
        return false;
    }

    /** The lowest sensitivity that counts {@code level} as movement, or -1 if none does. */
    static int sensitivityToCatch(float level) {
        for (int s = 1; s <= 100; s++) if (level >= threshold(s)) return s;
        return -1;
    }
}
