package com.miroir.core;

/**
 * Tells movement from a still picture, in small grey copies of the stream the app's compositor
 * hands it a few times a second. Found with {@link Modules#first}; ONVIF has it, to tell NVRs.
 */
public interface MotionSensor {
    /** 1 (only large movements) to 100 (the smallest ones). Applies from the next copy. */
    void setSensitivity(int s);

    /** How long motion stays on after the last movement. */
    void setHoldMs(long ms);

    /** Forgets the background, after a new picture size or source. */
    void reset();

    /**
     * Takes a new copy, {@code luma} holding one byte of brightness per pixel, row by row.
     * Returns true when motion started or ended.
     */
    boolean update(byte[] luma, int w, int h, long nowMs);

    /** Ends motion once the hold time passed without movement. Returns true when it ended. */
    boolean check(long nowMs);

    boolean motion();

    /** The share of the picture that changed in the last copy. */
    float level();

    /** The share that must change for movement at the sensitivity set. */
    float threshold();

    /** The lowest sensitivity that counts {@code level} as movement, or -1 if none does. */
    int lowestSensitivityFor(float level);
}
