package com.miroir.core;

import android.graphics.Bitmap;

/** What a {@link VideoStep} draws on: the streamed picture, never flipped. */
public interface Overlay {
    int width();

    int height();

    /**
     * Draws {@code b}, already multiplied by its alpha, with its top left corner at x, y. The
     * picture is uploaded again only when {@code fresh}; until then {@code owner}'s last one is reused.
     */
    void image(Object owner, Bitmap b, boolean fresh, float x, float y);

    /**
     * Draws a camera's live picture, cropped to fill the box, its corners rounded by {@code radius}:
     * {@code which} 0 for the main camera, 1 for the second. {@code turn}: below 0 upright as the
     * phone is held, else that far clockwise. Nothing when that camera isn't sending, or when the
     * main camera is the whole picture.
     */
    default void camera(int which, float x, float y, float w, float h, float radius, int turn) {}

    /**
     * Runs {@code e} over the area x, y, w by h of what's drawn so far, laid out as
     * {@link #image}'s. False when it couldn't: the app then covers the area black; where it has
     * no effects at all, the step must hide the area itself.
     */
    default boolean effect(Effect e, float x, float y, float w, float h) { return false; }
}
