package com.miroir;

import android.content.Intent;
import android.media.AudioFormat;

/**
 * The audio chain's two ends, as the Sound page sets them: the source at its start (what the phone
 * plays, or its microphone) and the codec at its end, with its format. Kept in {@link Settings};
 * the page, the service's start and the Audio composer read them here. Never a step of the chain.
 */
final class SoundEnds {
    static final String PHONE = "phone", MIC = "mic";
    static final int[] RATES = {16000, 22050, 44100, 48000};
    static final int[] CHANNELS = {1, 2};
    static final int[] ENCODINGS = {AudioFormat.ENCODING_PCM_8BIT, AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_PCM_FLOAT};
    static final String[] CODECS = {MiroirService.CODEC_PCM, MiroirService.CODEC_OPUS};
    /** The quality presets: rate, channels and encoding at once. Custom is any other mix. */
    static final String SPEECH = "speech", MUSIC = "music", STUDIO = "studio", CUSTOM = "custom";
    static final String[] QUALITIES = {SPEECH, MUSIC, STUDIO, CUSTOM};
    private static final int[][] PRESETS = {
        {16000, 1, AudioFormat.ENCODING_PCM_16BIT},
        {48000, 2, AudioFormat.ENCODING_PCM_16BIT},
        // Opus sends 16-bit: there Studio is Music
        {48000, 2, AudioFormat.ENCODING_PCM_FLOAT},
    };

    private final Settings s;

    SoundEnds(Settings s) { this.s = s; }

    /** {@link #PHONE} or {@link #MIC}, as picked; what this phone can give is {@link MiroirService#soundSourceFor}'s. */
    String source() { return MIC.equals(s.getString(Settings.KEY_SOUND_SOURCE, PHONE)) ? MIC : PHONE; }
    void source(String v) { s.putString(Settings.KEY_SOUND_SOURCE, MIC.equals(v) ? MIC : PHONE); }

    String codec() { return MiroirService.CODEC_OPUS.equals(s.getString(Settings.KEY_AUDIO_CODEC, MiroirService.CODEC_PCM)) ? MiroirService.CODEC_OPUS : MiroirService.CODEC_PCM; }
    void codec(String v) { s.putString(Settings.KEY_AUDIO_CODEC, MiroirService.CODEC_OPUS.equals(v) ? v : MiroirService.CODEC_PCM); }

    int rate() { return s.getInt(Settings.KEY_AUDIO_SAMPLE_RATE, 44100); }
    void rate(int v) { s.putInt(Settings.KEY_AUDIO_SAMPLE_RATE, v); }

    int channels() { return s.getInt(Settings.KEY_AUDIO_CHANNELS, 2); }
    void channels(int v) { s.putInt(Settings.KEY_AUDIO_CHANNELS, v); }

    int encoding() { return s.getInt(Settings.KEY_AUDIO_ENCODING, AudioFormat.ENCODING_PCM_16BIT); }
    void encoding(int v) { s.putInt(Settings.KEY_AUDIO_ENCODING, v); }

    /** The preset the stored rate, channels and encoding match, or {@link #CUSTOM}. */
    String quality() {
        for (int i = 0; i < PRESETS.length; i++)
            if (PRESETS[i][0] == rate() && PRESETS[i][1] == channels() && PRESETS[i][2] == encoding()) return QUALITIES[i];
        return CUSTOM;
    }

    /** Sets a preset's three values; {@link #CUSTOM} keeps them as they are. */
    void quality(String q) {
        int i = java.util.Arrays.asList(QUALITIES).indexOf(q);
        if (i < 0 || i >= PRESETS.length) return;
        rate(PRESETS[i][0]);
        channels(PRESETS[i][1]);
        encoding(PRESETS[i][2]);
    }

    /** The source's name, for the page's summary and the composer's source row. */
    static int name(String source) { return MIC.equals(source) ? R.string.sound_source_mic : R.string.source_phone_sound; }

    /** A source as adb gives it: phone (or apps) and mic; anything else is null. */
    static String parseSource(String v) {
        if (v == null) return null;
        switch (v.trim().toLowerCase(java.util.Locale.ROOT)) {
            case PHONE: case "apps": return PHONE;
            case MIC: return MIC;
            default: return null;
        }
    }

    void putExtras(Intent svc) {
        svc.putExtra(MiroirService.EXTRA_SOUND_SOURCE, source());
        svc.putExtra(MiroirService.EXTRA_AUDIO_CODEC, codec());
        svc.putExtra(MiroirService.EXTRA_AUDIO_SR, rate());
        svc.putExtra(MiroirService.EXTRA_AUDIO_CH, channels());
        svc.putExtra(MiroirService.EXTRA_AUDIO_ENC, encoding());
    }
}
