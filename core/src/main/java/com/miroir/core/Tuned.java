package com.miroir.core;

/**
 * What auto quality changes in a module, as the module declares it ({@link Module#tuned}): the
 * service changes only that, and the map of the build draws it.
 */
public final class Tuned {
    private Tuned() {}

    /** The encoder's quality: H.264's bitrate, a JPEG's quality */
    public static final int QUALITY = 1;
    /** The picture's size: the screen is captured again, smaller */
    public static final int SIZE = 2;
    /** Frames a second: the encoder's pace, a camera's own */
    public static final int FRAME_RATE = 4;

    /** In words, for the map: "quality, frame rate". */
    public static String words(int tuned) {
        java.util.List<String> w = new java.util.ArrayList<>();
        if ((tuned & QUALITY) != 0) w.add("quality");
        if ((tuned & SIZE) != 0) w.add("size");
        if ((tuned & FRAME_RATE) != 0) w.add("frame rate");
        return String.join(", ", w);
    }
}
