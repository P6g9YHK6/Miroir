package com.miroir.core;

/**
 * How a video chain shows the picture so far, as bits. SWAP trades the picture's x and y first,
 * then the flips mirror: a quarter turn clockwise is SWAP with FLIP_X, three quarters SWAP with
 * FLIP_Y, a half both flips.
 */
public final class Look {
    public static final int GRAY = 1, FLIP_X = 2, FLIP_Y = 4, SWAP = 8;

    private Look() {}

    /** {@code a}, then {@code b}. */
    public static int combine(int a, int b) {
        // Swapped after it, a's flips are on the other axes
        if ((b & SWAP) != 0) a = (a & (GRAY | SWAP)) | ((a & FLIP_X) != 0 ? FLIP_Y : 0) | ((a & FLIP_Y) != 0 ? FLIP_X : 0);
        return ((a | b) & GRAY) | ((a ^ b) & (FLIP_X | FLIP_Y | SWAP));
    }

    public static int of(VideoStep s) {
        int t = ((s.turn() % 360) + 360) % 360;
        int turned = t == 90 ? SWAP | FLIP_X : t == 180 ? FLIP_X | FLIP_Y : t == 270 ? SWAP | FLIP_Y : 0;
        return combine(turned, (s.gray() ? GRAY : 0) | (s.flipX() ? FLIP_X : 0) | (s.flipY() ? FLIP_Y : 0));
    }
}
