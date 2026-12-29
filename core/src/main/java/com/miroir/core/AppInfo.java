package com.miroir.core;

/** What modules may ask about the app they're in, set by the app before it lists them. */
public final class AppInfo {
    private AppInfo() {}

    /** Miroir Light: no HTTPS, no plugins, the fewest parts. */
    public static volatile boolean light;
}
