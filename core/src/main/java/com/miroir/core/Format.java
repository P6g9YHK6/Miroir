package com.miroir.core;

import java.io.IOException;
import java.net.Socket;
import java.util.List;
import java.util.Map;

/** A container on its own paths: wraps the codecs' output for players (MP4, WebM...). */
public interface Format extends Module {
    /** The ids of the codecs it can carry, such as "h264". */
    List<String> carries();

    /** What one of its paths carries, when they differ. */
    default List<String> carries(String path) { return carries(); }

    /** The paths it answers, such as "/live.mp4". */
    List<String> paths();

    /** The path an app opens directly, listed under Direct links; null for none. */
    default String link() { return null; }

    /** A viewer on one of its paths, let in already: keeps the connection until it ends. */
    void serve(String path, Socket socket, Map<String, String> headers, String query) throws IOException;

    /** Viewers connected now. */
    int viewers();

    /** Whether any of them needs sound, which keeps the recording going. */
    default boolean wantsSound() { return false; }

    /** Whether any of them needs sound in {@code codec}: that encoder runs only while one does. */
    default boolean wantsSound(String codec) { return carries().contains(codec) && wantsSound(); }

    /** It tells how its slowest viewer keeps up ({@link #worstDelivered}): auto quality follows it. */
    default boolean reportsPace() { return false; }

    /** The worst share of frames delivered since the last look, -1 without viewers: see FanOut. */
    default float worstDelivered() { return -1; }

    /** The next frames would reference ones viewers never got: each starts again from a keyframe. */
    default void restart() {}

    /** The stream ends or changes: every viewer is hung up. */
    void closeAll();
}
