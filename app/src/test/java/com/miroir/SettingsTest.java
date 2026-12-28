package com.miroir;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Settings must survive across process restarts, so persistence is tested via a fresh instance. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SettingsTest {

    @Test
    public void intSurvivesANewInstance() {
        new Settings(RuntimeEnvironment.getApplication()).putInt("port", 9090);
        Settings reopened = new Settings(RuntimeEnvironment.getApplication());
        assertEquals(9090, reopened.getInt("port", -1));
    }

    @Test
    public void booleanSurvivesANewInstance() {
        new Settings(RuntimeEnvironment.getApplication()).putBoolean("auto_restart", true);
        Settings reopened = new Settings(RuntimeEnvironment.getApplication());
        assertTrue(reopened.getBoolean("auto_restart", false));
    }

    @Test
    public void stringSurvivesANewInstance() {
        new Settings(RuntimeEnvironment.getApplication()).putString("basic_user", "alice");
        Settings reopened = new Settings(RuntimeEnvironment.getApplication());
        assertEquals("alice", reopened.getString("basic_user", null));
    }

    @Test
    public void missingKeyFallsBackToDefault() {
        Settings settings = new Settings(RuntimeEnvironment.getApplication());
        assertEquals(42, settings.getInt("never_written", 42));
        assertFalse(settings.getBoolean("never_written_bool", false));
        assertEquals("fallback", settings.getString("never_written_str", "fallback"));
    }


    /** The mods' old switches become chains once, drawn as before: the stamp over the flip and gray. */
    @Test
    public void oldModSwitchesMoveIntoChains() {
        Settings s = new Settings(RuntimeEnvironment.getApplication());
        s.putBoolean("timestamp", true);
        s.putBoolean("grayscale", true);
        s.putString("flip", "vertical");
        s.putString("eq", "custom");
        s.putString("eq_bands", "1,2,3,4,5");
        s.moveModsIntoChains();
        assertEquals("[{\"kind\":\"flip\",\"on\":true,\"set\":\"vertical\"},{\"kind\":\"gray\",\"on\":true,\"set\":\"\"},"
            + "{\"kind\":\"stamp\",\"on\":true,\"set\":\"bl\"}]", s.getString(Settings.KEY_VIDEO_MODS, null));
        assertEquals("[{\"kind\":\"eq\",\"on\":true,\"set\":\"custom 1,2,3,4,5\"}]", s.getString(Settings.KEY_AUDIO_MODS, null));
        assertFalse(s.getBoolean("timestamp", false));
        // Once: a chain changed since stays as it is
        s.putString(Settings.KEY_VIDEO_MODS, "[]");
        s.putBoolean("grayscale", true);
        s.moveModsIntoChains();
        assertEquals("[]", s.getString(Settings.KEY_VIDEO_MODS, null));
    }
}
