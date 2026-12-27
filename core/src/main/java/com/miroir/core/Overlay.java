package com.miroir.core;

import android.graphics.Bitmap;

/** What a {@link Mod} draws on: the streamed picture, never flipped. */
public interface Overlay {
    int width();

    int height();

    /**
     * Draws {@code b}, already multiplied by its alpha, with its top left corner at x, y. The
     * picture is uploaded again only when {@code fresh}; until then {@code owner}'s last one is reused.
     */
    void image(Object owner, Bitmap b, boolean fresh, float x, float y);
}
