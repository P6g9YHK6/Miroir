package com.miroir.core;

/** Where the cameras go in the picture: a bubble over the screen, or the cameras alone. */
public interface CameraLayout extends Module {
    /** The camera alone, or over the screen. */
    int INSTEAD = 1, OVER = 2;
    int TOP_LEFT = 0, TOP_RIGHT = 1, BOTTOM_LEFT = 2, BOTTOM_RIGHT = 3;
    int SMALL = 0, MEDIUM = 1, LARGE = 2;
    /** With a second camera, the camera alone: one big and the other in a corner, side by side, or one above the other. */
    int BUBBLE = 0, SIDE = 1, STACK = 2;

    /**
     * Where the camera goes, and the second one when {@code two}: left, top, width, height and the
     * corner radius, in a {@code w} by {@code h} stream; null for the second without one. Each
     * camera's shape once upright is {@code a1} and {@code a2}.
     */
    float[][] place(int mode, int layout, boolean two, int w, int h, int corner, int size, float a1, float a2);
}
