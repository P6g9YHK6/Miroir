package com.miroir;

import android.Manifest;
import android.media.AudioFormat;
import android.view.View;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The Sound page sets the audio chain's two ends, and never the chain. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SoundPageTest {
    private static final String CHAIN = "[{\"kind\":\"eq\",\"on\":true,\"set\":\"voice\"},{\"kind\":\"mic\",\"on\":true,\"set\":\"60\"}]";

    private static Settings settings() { return new Settings(RuntimeEnvironment.getApplication()); }

    @Before
    public void setUp() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO);
        settings().putString(Settings.KEY_VIDEO_MODS, "[]");
        settings().putString(Settings.KEY_AUDIO_MODS, CHAIN);
    }

    private static ActivityController<MainActivity> open() {
        return Robolectric.buildActivity(MainActivity.class).setup();
    }

    @Test
    public void sourceButtonsSetTheSourceAndLeaveTheChain() {
        ActivityController<MainActivity> c = open();
        MainActivity a = c.get();
        assertEquals(SoundEnds.PHONE, settings().getString(Settings.KEY_SOUND_SOURCE, null));
        assertTrue(a.findViewById(R.id.btn_source_phone).isSelected());
        a.findViewById(R.id.btn_source_mic).performClick();
        assertEquals(SoundEnds.MIC, settings().getString(Settings.KEY_SOUND_SOURCE, null));
        assertTrue(a.findViewById(R.id.btn_source_mic).isSelected());
        assertEquals(CHAIN, settings().getString(Settings.KEY_AUDIO_MODS, null));
        a.findViewById(R.id.btn_source_sound_none).performClick();
        assertFalse(settings().getBoolean(Settings.KEY_AUDIO_ENABLED, true));
        assertTrue(a.findViewById(R.id.btn_source_sound_none).isSelected());
        // Back to the last real source, kept
        a.findViewById(R.id.btn_source_mic).performClick();
        assertTrue(settings().getBoolean(Settings.KEY_AUDIO_ENABLED, false));
        a.findViewById(R.id.btn_source_phone).performClick();
        assertEquals(SoundEnds.PHONE, settings().getString(Settings.KEY_SOUND_SOURCE, null));
        assertEquals(CHAIN, settings().getString(Settings.KEY_AUDIO_MODS, null));
        c.destroy();
    }

    @Test
    public void codecButtonsAndOpusGreysTheEncoding() {
        ActivityController<MainActivity> c = open();
        MainActivity a = c.get();
        a.findViewById(R.id.btn_quality_custom).performClick();
        assertEquals(View.VISIBLE, a.findViewById(R.id.block_sound_custom).getVisibility());
        assertTrue(a.findViewById(R.id.btn_encoding_float).isEnabled());
        a.findViewById(R.id.btn_audio_opus).performClick();
        assertEquals(MiroirService.CODEC_OPUS, settings().getString(Settings.KEY_AUDIO_CODEC, null));
        assertTrue(a.findViewById(R.id.btn_audio_opus).isSelected());
        assertFalse(a.findViewById(R.id.btn_encoding_float).isEnabled());
        assertFalse(a.findViewById(R.id.btn_rate_16k).isEnabled());
        assertTrue(a.findViewById(R.id.btn_channels_mono).isEnabled());
        a.findViewById(R.id.btn_audio_pcm).performClick();
        assertEquals(MiroirService.CODEC_PCM, settings().getString(Settings.KEY_AUDIO_CODEC, null));
        assertTrue(a.findViewById(R.id.btn_encoding_float).isEnabled());
        assertEquals(CHAIN, settings().getString(Settings.KEY_AUDIO_MODS, null));
        c.destroy();
    }

    @Test
    public void qualityPresetsAreAViewOverTheThreeSettings() {
        ActivityController<MainActivity> c = open();
        MainActivity a = c.get();
        // 44.1 kHz by default: no preset
        assertTrue(a.findViewById(R.id.btn_quality_custom).isSelected());
        a.findViewById(R.id.btn_quality_speech).performClick();
        assertEquals(16000, settings().getInt(Settings.KEY_AUDIO_SAMPLE_RATE, 0));
        assertEquals(1, settings().getInt(Settings.KEY_AUDIO_CHANNELS, 0));
        assertEquals(View.GONE, a.findViewById(R.id.block_sound_custom).getVisibility());
        assertEquals("16 kHz, Mono, 16-bit", ((TextView) a.findViewById(R.id.tv_sound_quality)).getText().toString());
        a.findViewById(R.id.btn_quality_studio).performClick();
        assertEquals(AudioFormat.ENCODING_PCM_FLOAT, settings().getInt(Settings.KEY_AUDIO_ENCODING, 0));
        assertEquals("48 kHz, Stereo, Float", ((TextView) a.findViewById(R.id.tv_sound_quality)).getText().toString());
        // By hand: Custom, even on a preset's values
        a.findViewById(R.id.btn_quality_custom).performClick();
        a.findViewById(R.id.btn_encoding_16bit).performClick();
        assertTrue(a.findViewById(R.id.btn_quality_custom).isSelected());
        c.destroy();
        // Opened again, the saved values show their preset
        c = open();
        assertTrue(c.get().findViewById(R.id.btn_quality_music).isSelected());
        c.destroy();
    }

    @Test
    public void soundEndsRead() {
        SoundEnds e = new SoundEnds(settings());
        assertEquals(SoundEnds.CUSTOM, e.quality());
        e.quality(SoundEnds.MUSIC);
        assertEquals(SoundEnds.MUSIC, e.quality());
        e.channels(1);
        assertEquals(SoundEnds.CUSTOM, e.quality());
        assertEquals(SoundEnds.PHONE, SoundEnds.parseSource("apps"));
        assertEquals(SoundEnds.PHONE, SoundEnds.parseSource("phone"));
        assertEquals(SoundEnds.MIC, SoundEnds.parseSource(" MIC "));
        assertNull(SoundEnds.parseSource("both"));
        android.content.Intent i = new android.content.Intent();
        e.source(SoundEnds.MIC);
        e.putExtras(i);
        assertEquals(SoundEnds.MIC, i.getStringExtra(MiroirService.EXTRA_SOUND_SOURCE));
    }

    /** What the service records for each source, with or without the screen capture. */
    @Test
    public void theServicePicksWhatToRecord() {
        MiroirService.Capture c = MiroirService.captureFor(SoundEnds.MIC, false, true, true);
        assertEquals(SoundEnds.MIC, c.base);
        assertFalse(c.micBeside);
        assertFalse(c.silentBase);
        // The microphone needs no screen capture
        assertEquals(SoundEnds.MIC, MiroirService.captureFor(SoundEnds.MIC, true, false, true).base);
        assertNull(MiroirService.captureFor(SoundEnds.MIC, false, true, false));
        c = MiroirService.captureFor(SoundEnds.PHONE, false, true, true);
        assertEquals(SoundEnds.PHONE, c.base);
        assertFalse(c.micBeside);
        // Microphone steps: recorded beside the phone's sound
        assertTrue(MiroirService.captureFor(SoundEnds.PHONE, true, true, true).micBeside);
        assertFalse(MiroirService.captureFor(SoundEnds.PHONE, true, true, false).micBeside);
        // No screen capture: the phone's sound can't be had, the steps' microphone over silence
        c = MiroirService.captureFor(SoundEnds.PHONE, true, false, true);
        assertEquals(SoundEnds.MIC, c.base);
        assertTrue(c.silentBase);
        assertNull(MiroirService.captureFor(SoundEnds.PHONE, false, false, true));
    }

    @Test
    public void theLevelIsThePeak() {
        byte[] pcm = {0, 0, 0, 0x40, 0, (byte) 0xC0};
        assertEquals(500, SoundLevel.peak(pcm, 6, AudioFormat.ENCODING_PCM_16BIT));
        assertEquals(0, SoundLevel.peak(new byte[]{(byte) 128, (byte) 128}, 2, AudioFormat.ENCODING_PCM_8BIT));
        int half = Float.floatToIntBits(-0.5f);
        byte[] f = {(byte) half, (byte) (half >> 8), (byte) (half >> 16), (byte) (half >> 24)};
        assertEquals(500, SoundLevel.peak(f, 4, AudioFormat.ENCODING_PCM_FLOAT));
        SoundLevel.add(pcm, 6, AudioFormat.ENCODING_PCM_16BIT);
        assertEquals(500, SoundLevel.take());
        assertEquals(0, SoundLevel.take());
        assertEquals(1000, SoundLevel.meter(1000));
        assertEquals(0, SoundLevel.meter(1));
    }
}
