package com.miroir.core;

/** Something drawn on the picture as it's streamed, over the screen and the cameras. */
public interface Mod extends Module {
    /** Its setting's key, in the app's settings and for adb, viewers and ONVIF. */
    String key();

    boolean on();

    void set(boolean on);

    /** How often it may change on a still picture, in ms (a clock); 0 when it never does. */
    default long redrawMs() { return 0; }

    /** Whether it looks different now from when it was last drawn. */
    default boolean changed(long nowMs) { return false; }

    /** On the compositor's GL thread, after the picture: draws through {@code o}. */
    void draw(Overlay o, long nowMs);
}
