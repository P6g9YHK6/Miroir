package com.miroir.presets;

import com.miroir.core.AppFeature;

/** Ready-made settings for a use: a presentation, a game, a dashboard, e-ink, music; see {@link Preset}. */
public final class Presets implements AppFeature {
    @Override public String id() { return "presets"; }
    @Override public String label() { return "presets"; }
}
