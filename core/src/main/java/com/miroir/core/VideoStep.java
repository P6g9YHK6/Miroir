package com.miroir.core;

/**
 * A step of the video composer. It changes how everything before it in the chain looks (gray,
 * flipped), draws over it, or both: the look first, then what it draws.
 */
public interface VideoStep extends Step {
    default boolean gray() { return false; }

    /** Mirrored left to right. */
    default boolean flipX() { return false; }

    /** Upside down. */
    default boolean flipY() { return false; }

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
