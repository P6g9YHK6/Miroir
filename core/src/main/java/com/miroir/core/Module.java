package com.miroir.core;

/** One piece Miroir is built with: a source, codec, mod or target. The app lists the ones it has. */
public interface Module {
    /** Short and stable: settings, adb and logs use it */
    String id();

    /** Its name on the map of the build (README and site) */
    default String label() { return id(); }

    /** Drawn on the map of the build; a hidden one isn't, not even its name. */
    default boolean onMap() { return true; }

    /** The ids of the modules it can't work without, such as the formats a target plays. */
    default java.util.List<String> needs() { return java.util.Collections.emptyList(); }
    /** What auto quality changes in it, from {@link Tuned}; 0 for nothing. */
    default int tuned() { return 0; }

    /** The service is up: what the module may ask of it from now on. */
    default void attach(Hub hub) {}

    /** The service is going: the module lets go of everything. */
    default void detach() {}

    /** The settings it declares, for the app to keep, show and take over adb. */
    default java.util.List<Setting> settings() { return java.util.Collections.emptyList(); }
}
