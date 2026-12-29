package com.miroir.presets;

import com.miroir.core.AppFeature;
import com.miroir.core.Preset;

import java.util.Arrays;
import java.util.List;

/** Ready-made settings for a use: a presentation, a game, a dashboard, e-ink, music. Auth and port are left alone on purpose. */
public final class Presets implements AppFeature, com.miroir.core.Presets {
    private static final List<Preset> ALL = Arrays.asList(
        preset("presentation", "preset_presentation", 15, 70, false, true, 75, 44100),
        preset("gaming", "preset_gaming", 60, 85, true, true, 100, 48000),
        preset("dashboard", "preset_dashboard", 5, 50, false, true, 75, 44100),
        preset("low_bandwidth", "preset_low_bw", 10, 40, false, false, 50, 44100),
        // A gray screen that changes now and then: MJPEG, since below a frame a second is MJPEG's
        new Preset("eink", "preset_eink", "preset_eink_hint", 1, 60, false, true, 75, 44100, 2000, true, false, null),
        // The sound alone, in Opus: the picture settings stay as they were
        new Preset("music", "preset_music", "preset_music_hint", 24, 70, true, true, 100, 48000, 0, false, true, "preset_music_spec"));

    private static Preset preset(String id, String name, int fps, int quality, boolean audio, boolean keepAwake, int percent, int rate) {
        return new Preset(id, name, name + "_hint", fps, quality, audio, keepAwake, percent, rate, 0, false, false, null);
    }

    @Override public String id() { return "presets"; }
    @Override public String label() { return "presets"; }
    @Override public List<Preset> presets() { return ALL; }
}
