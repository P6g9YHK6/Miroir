package com.miroir.core;

/** Part of the app around the stream, on no flow: mDNS, presets, diagnostics. */
public interface AppFeature extends Module {
    /** The app's main page shows {@code view} at {@code place} ("version"): a feature may add to it. */
    default void decorate(String place, android.view.View view) {}
}
