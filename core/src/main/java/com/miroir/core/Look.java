package com.miroir.core;

/**
 * Changes how the whole picture looks (gray, flipped), as the compositor draws it. Unlike a
 * {@link Mod}, which draws over the picture, it's a setting of the compositor's shader.
 */
public interface Look extends Module {
    /** Its setting's key, in the app's settings and for adb. */
    String key();

    /** From its setting's value; an unknown one is its default. */
    void set(String value);

    /** Whether it changes the picture now. */
    boolean on();

    /** The picture in gray. */
    default boolean gray() { return false; }

    /** Mirrored left to right. */
    default boolean flipX() { return false; }

    /** Upside down. */
    default boolean flipY() { return false; }
}
