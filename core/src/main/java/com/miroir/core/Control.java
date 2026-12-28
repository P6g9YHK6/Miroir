package com.miroir.core;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who may control the phone: a switch per source, a target that {@link Target#controls}, such as
 * the browsers' remote or ONVIF's NVRs. Their commands reach the {@link Controller}s only through
 * here, and only while the phone lets that source.
 */
public final class Control {
    private static final Map<String, Boolean> allowed = new ConcurrentHashMap<>();

    private Control() {}

    /** The phone lets {@code source} control it, or not any more. */
    public static void allow(String source, boolean on) { allowed.put(source, on); }

    public static boolean allowed(String source) { return Boolean.TRUE.equals(allowed.get(source)); }

    /** The controller of {@code type} for {@code source}: null when this build has none or the source isn't let. */
    public static <T extends Controller> T to(String source, Class<T> type) {
        if (!allowed(source)) return null;
        java.util.List<T> found = Modules.of(type);
        return found.isEmpty() ? null : found.get(0);
    }

    /** The controller of {@code type} in this build, whoever asks: for the phone itself. */
    public static <T extends Controller> T find(Class<T> type) {
        java.util.List<T> found = Modules.of(type);
        return found.isEmpty() ? null : found.get(0);
    }
}
