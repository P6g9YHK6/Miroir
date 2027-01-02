package com.miroir.presets;

import com.miroir.core.Preset;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class PresetsTest {

    private static Preset find(String id) {
        for (Preset p : new Presets().presets()) if (p.id.equals(id)) return p;
        throw new AssertionError(id);
    }

    /** Ids are unique (adb applies PRESET_ID), and every value is one the settings accept. */
    @Test
    public void presetsAreUniqueAndInRange() {
        Set<String> ids = new HashSet<>();
        for (Preset p : new Presets().presets()) {
            assertTrue(p.id, ids.add(p.id));
            assertTrue(p.id, p.fps >= 1 && p.fps <= 60);
            assertTrue(p.id, p.quality >= 1 && p.quality <= 100);
            assertTrue(p.id, p.percent >= 1 && p.percent <= 100);
            assertTrue(p.id, p.sampleRate == 44100 || p.sampleRate == 48000);
            assertEquals(p.name + "_hint", p.hint);
        }
    }

    /** E-ink is gray, one frame every two seconds; music is the sound alone, with its own words. */
    @Test
    public void einkAndMusicAreSpecial() {
        Preset eink = find("eink"), music = find("music");
        assertTrue(eink.gray);
        assertEquals(2000, eink.frameMs);
        assertTrue(music.soundOnly && music.audio);
        assertNotNull(music.spec);
        assertFalse(find("gaming").soundOnly);
    }
}
