package com.miroir.core;

/**
 * Ready-made settings for a use, as a {@link Presets} module offers them. Its name and hint are
 * the app's words, by name ({@link Words}); adb applies it as PRESET_ and its id in capitals.
 */
public final class Preset {
    public final String id, name, hint;
    /** {@code percent}: the share of the screen streamed. {@code frameMs}: a frame every so long, below one a second. */
    public final int fps, quality, percent, sampleRate, frameMs;
    public final boolean audio, keepAwake, gray, soundOnly;
    /** What it sets in words, in place of the size, rate and sound; null for those. */
    public final String spec;

    public Preset(String id, String name, String hint, int fps, int quality, boolean audio, boolean keepAwake, int percent,
                  int sampleRate, int frameMs, boolean gray, boolean soundOnly, String spec) {
        this.id = id; this.name = name; this.hint = hint;
        this.fps = fps; this.quality = quality; this.audio = audio; this.keepAwake = keepAwake;
        this.percent = percent; this.sampleRate = sampleRate; this.frameMs = frameMs; this.gray = gray;
        this.soundOnly = soundOnly; this.spec = spec;
    }
}
