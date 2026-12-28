package com.miroir.core;

/** Acts on one source for {@link Control}: the phone's screen, the camera. */
public interface Controller extends Module {
    /** The id of the source it acts on, such as "screen". */
    String drives();

    /** How, on the map: "accessibility, adb". */
    String note();
}
