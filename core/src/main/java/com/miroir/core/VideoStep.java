package com.miroir.core;

/**
 * A step of the video composer. It changes how everything before it in the chain looks (gray,
 * flipped, turned, cropped), draws over it, or both: the look first, then what it draws.
 */
public interface VideoStep extends Step {
    default boolean gray() { return false; }

    /** Mirrored left to right. */
    default boolean flipX() { return false; }

    /** Upside down. */
    default boolean flipY() { return false; }

    /** How far it turns everything before it, clockwise: 0, 90, 180 or 270. A quarter turn swaps width and height. */
    default int turn() { return 0; }

    /**
     * What it cuts off everything before it, as shares of it from 0 to 1: left, top, right,
     * bottom; null when it cuts nothing. What's left fills the picture, and the stream's size follows
     * it ({@link Cut}).
     */
    default float[] crop() { return null; }

    /** Whether it draws over the picture; a step that only changes its look doesn't. */
    default boolean draws() { return false; }

    /** It draws a live picture (a camera): motion detection watches it, unlike a clock. */
    default boolean live() { return false; }

    /** How often it may change on a still picture, in ms (a clock); 0 when it never does. */
    default long redrawMs() { return 0; }

    /** Whether it looks different now from when it was last drawn. */
    default boolean changed(long nowMs) { return false; }

    /** On the compositor's GL thread: draws through {@code o}, over what the steps before it made. */
    default void draw(Overlay o, long nowMs) {}
}
