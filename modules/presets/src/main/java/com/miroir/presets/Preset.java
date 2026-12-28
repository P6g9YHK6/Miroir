package com.miroir.presets;

/** Video/audio profiles. Auth and port are left alone on purpose. */
public enum Preset {
    PRESENTATION (15, 70, false, true,  75,  44100),
    GAMING       (60, 85, true,  true,  100, 48000),
    DASHBOARD    (5,  50, false, true,  75,  44100),
    LOW_BANDWIDTH(10, 40, false, false, 50,  44100),
    // A gray screen that changes now and then: MJPEG, since below a frame a second is MJPEG's
    EINK         (1,  60, false, true,  75,  44100, 2000, true,  false),
    // The sound alone, in Opus: the picture settings stay as they were
    MUSIC        (24, 70, true,  true,  100, 48000, 0,    false, true);

    /** {@code percent}: the share of the screen streamed. {@code frameMs}: a frame every so long, below one a second. */
    public final int fps, quality, percent, sampleRate, frameMs;
    public final boolean audio, keepAwake, gray, soundOnly;

    Preset(int fps, int quality, boolean audio, boolean keepAwake, int percent, int sampleRate) {
        this(fps, quality, audio, keepAwake, percent, sampleRate, 0, false, false);
    }

    Preset(int fps, int quality, boolean audio, boolean keepAwake, int percent, int sampleRate, int frameMs, boolean gray,
           boolean soundOnly) {
        this.fps = fps; this.quality = quality; this.audio = audio; this.keepAwake = keepAwake;
        this.percent = percent; this.sampleRate = sampleRate; this.frameMs = frameMs; this.gray = gray;
        this.soundOnly = soundOnly;
    }
}
