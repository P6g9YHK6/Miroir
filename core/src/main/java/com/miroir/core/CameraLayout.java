package com.miroir.core;

/** Where a camera goes in the picture: the whole of it, or a bubble over the screen. */
public interface CameraLayout extends Module {
    /** The camera alone, or over the screen. */
    int INSTEAD = 1, OVER = 2;
    int TOP_LEFT = 0, TOP_RIGHT = 1, BOTTOM_LEFT = 2, BOTTOM_RIGHT = 3;
    int SMALL = 0, MEDIUM = 1, LARGE = 2;
}
