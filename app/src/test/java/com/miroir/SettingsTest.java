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

    /** The camera over the screen becomes bubbles first in the chain: the second camera's across. */
    @Test
    public void theCameraOverTheScreenMovesIntoTheChain() {
        Settings s = new Settings(RuntimeEnvironment.getApplication());
        s.putString(Settings.KEY_VIDEO_MODS, "[{\"kind\":\"gray\",\"on\":true,\"set\":\"\"}]");
        s.putString(Settings.KEY_AUDIO_MODS, "[]");
        s.putInt(CameraSource.KEY_MODE, Compositor.OVER);
        s.putInt("camera_corner", Compositor.TOP_LEFT);
        s.putInt("camera_size", Compositor.LARGE);
        s.putBoolean("camera_second", true);
        s.moveModsIntoChains();
        assertEquals("[{\"kind\":\"bubble\",\"on\":true,\"set\":\"tl large main\"},{\"kind\":\"bubble\",\"on\":true,\"set\":\"tr large second\"},"
            + "{\"kind\":\"gray\",\"on\":true,\"set\":\"\"}]", s.getString(Settings.KEY_VIDEO_MODS, null));
        assertEquals(0, s.getInt(CameraSource.KEY_MODE, -1));
        // Set again by an older build, nothing doubles
        String once = s.getString(Settings.KEY_VIDEO_MODS, null);
        s.putInt(CameraSource.KEY_MODE, Compositor.OVER);
        s.moveModsIntoChains();
        assertEquals(once, s.getString(Settings.KEY_VIDEO_MODS, null));
        // The camera alone stays a mode of the camera
        s.putInt(CameraSource.KEY_MODE, Compositor.INSTEAD);
        s.moveModsIntoChains();
        assertEquals(Compositor.INSTEAD, s.getInt(CameraSource.KEY_MODE, -1));
    }

    /** The camera alone with a second camera becomes the camera source and a bubble of the second; a fixed turn, a turn step. */
    @Test
    public void theCameraAloneMovesIntoTheChain() {
        Settings s = new Settings(RuntimeEnvironment.getApplication());
        s.putString(Settings.KEY_VIDEO_MODS, "[{\"kind\":\"stamp\",\"on\":true,\"set\":\"bl\"}]");
        s.putString(Settings.KEY_AUDIO_MODS, "[]");
        s.putInt(CameraSource.KEY_MODE, Compositor.INSTEAD);
        s.putInt("camera_corner", Compositor.TOP_RIGHT);
        s.putInt("camera_size", Compositor.SMALL);
        s.putBoolean("camera_second", true);
        s.putInt("camera_layout", 1);
        s.putInt("camera_turn", 90);
        s.moveModsIntoChains();
        String once = s.getString(Settings.KEY_VIDEO_MODS, null);
        assertEquals("[{\"kind\":\"turn\",\"on\":true,\"set\":\"90\"},{\"kind\":\"bubble\",\"on\":true,\"set\":\"tr small second 90\"},"
            + "{\"kind\":\"stamp\",\"on\":true,\"set\":\"bl\"}]", once);
        assertEquals(Compositor.INSTEAD, s.getInt(CameraSource.KEY_MODE, -1));
        assertFalse(s.getBoolean("camera_second", false));
        assertEquals(-1, s.getInt("camera_turn", -1));
        // Set again by an older build, nothing doubles
        s.putBoolean("camera_second", true);
        s.putInt("camera_turn", 90);
        s.moveModsIntoChains();
        assertEquals(once, s.getString(Settings.KEY_VIDEO_MODS, null));
        // Over the screen, a fixed turn is each bubble's own
        s.putString(Settings.KEY_VIDEO_MODS, "[{\"kind\":\"bubble\",\"on\":true,\"set\":\"br medium main\"},"
            + "{\"kind\":\"bubble\",\"on\":true,\"set\":\"bl medium second 270\"}]");
        s.putInt(CameraSource.KEY_MODE, 0);
        s.putInt("camera_turn", 180);
        s.moveModsIntoChains();
        assertEquals("[{\"kind\":\"bubble\",\"on\":true,\"set\":\"br medium main 180\"},"
            + "{\"kind\":\"bubble\",\"on\":true,\"set\":\"bl medium second 270\"}]", s.getString(Settings.KEY_VIDEO_MODS, null));
        // Turning with the phone was the camera's own way: nothing to move
        s.putInt("camera_turn", -1);
        s.moveModsIntoChains();
        assertFalse(s.getString(Settings.KEY_VIDEO_MODS, "").contains("auto"));
    }

    /** From before the composers: the microphone alone is the source again; both, a microphone step first. */
    @Test
    public void theOldSoundSourceMoves() {
        Settings s = new Settings(RuntimeEnvironment.getApplication());
        s.putString(Settings.KEY_VIDEO_MODS, "[]");
        s.putString(Settings.KEY_AUDIO_MODS, "[{\"kind\":\"eq\",\"on\":true,\"set\":\"voice\"}]");
        s.putString("sound_source", "mic");
        s.moveModsIntoChains();
        assertEquals("[{\"kind\":\"eq\",\"on\":true,\"set\":\"voice\"}]", s.getString(Settings.KEY_AUDIO_MODS, null));
        assertEquals(SoundEnds.MIC, s.getString(Settings.KEY_SOUND_SOURCE, null));
        assertEquals(null, s.getString("sound_source", null));
        s.moveModsIntoChains();
        assertEquals(SoundEnds.MIC, s.getString(Settings.KEY_SOUND_SOURCE, null));

        Settings t = fresh();
        t.putString(Settings.KEY_AUDIO_MODS, "[{\"kind\":\"eq\",\"on\":true,\"set\":\"voice\"}]");
        t.putString("sound_source", "both");
        t.moveModsIntoChains();
        assertEquals("[{\"kind\":\"mic\",\"on\":true,\"set\":\"100\"},{\"kind\":\"eq\",\"on\":true,\"set\":\"voice\"}]",
            t.getString(Settings.KEY_AUDIO_MODS, null));
        assertEquals(SoundEnds.PHONE, t.getString(Settings.KEY_SOUND_SOURCE, null));
    }

    /** The microphone alone as a chain, a volume at 0 then the microphone at 100 first: the Microphone source, once. */
    @Test
    public void theMicAlonePairBecomesTheSource() {
        Settings s = fresh();
        s.putString(Settings.KEY_AUDIO_MODS, "[{\"kind\":\"volume\",\"on\":true,\"set\":\"0\"},{\"kind\":\"mic\",\"on\":true,\"set\":\"100\"},"
            + "{\"kind\":\"eq\",\"on\":true,\"set\":\"voice\"}]");
        s.moveModsIntoChains();
        assertEquals(SoundEnds.MIC, s.getString(Settings.KEY_SOUND_SOURCE, null));
        assertEquals("[{\"kind\":\"eq\",\"on\":true,\"set\":\"voice\"}]", s.getString(Settings.KEY_AUDIO_MODS, null));
        // Once: the same pair put back later stays
        String again = "[{\"kind\":\"volume\",\"on\":true,\"set\":\"0\"},{\"kind\":\"mic\",\"on\":true,\"set\":\"100\"}]";
        s.putString(Settings.KEY_AUDIO_MODS, again);
        s.moveModsIntoChains();
        assertEquals(again, s.getString(Settings.KEY_AUDIO_MODS, null));
    }

    /** Anything but that exact pair at the start stays as it is, with the phone's sound as the source. */
    @Test
    public void otherChainsStay() {
        String[] chains = {
            "[]",
            "[{\"kind\":\"mic\",\"on\":true,\"set\":\"100\"}]",
            "[{\"kind\":\"volume\",\"on\":true,\"set\":\"0\"},{\"kind\":\"mic\",\"on\":true,\"set\":\"80\"}]",
            "[{\"kind\":\"volume\",\"on\":false,\"set\":\"0\"},{\"kind\":\"mic\",\"on\":true,\"set\":\"100\"}]",
            "[{\"kind\":\"eq\",\"on\":true,\"set\":\"voice\"},{\"kind\":\"volume\",\"on\":true,\"set\":\"0\"},{\"kind\":\"mic\",\"on\":true,\"set\":\"100\"}]",
            // Moved under the steps, the source is no longer above them
            "[{\"kind\":\"volume\",\"on\":true,\"set\":\"0\"},{\"kind\":\"mic\",\"on\":true,\"set\":\"100\"},{\"kind\":\"source\"}]",
        };
        for (String chain : chains) {
            Settings s = fresh();
            s.putString(Settings.KEY_AUDIO_MODS, chain);
            s.moveModsIntoChains();
            assertEquals(chain, s.getString(Settings.KEY_AUDIO_MODS, null));
            assertEquals(chain, SoundEnds.PHONE, s.getString(Settings.KEY_SOUND_SOURCE, null));
        }
    }

    private static Settings fresh() {
        RuntimeEnvironment.getApplication().getSharedPreferences("miroir_settings", 0).edit().clear().commit();
        Settings s = new Settings(RuntimeEnvironment.getApplication());
        s.putString(Settings.KEY_VIDEO_MODS, "[]");
        return s;
    }

    /** The old crop becomes a crop step first in the chain, where it cut the screen alone; "off" adds none. */
    @Test
    public void theCropMovesIntoTheChain() {
        Settings s = new Settings(RuntimeEnvironment.getApplication());
        s.putString(Settings.KEY_VIDEO_MODS, "[{\"kind\":\"stamp\",\"on\":true,\"set\":\"bl\"}]");
        s.putString(Settings.KEY_AUDIO_MODS, "[]");
        s.putString("crop", "0,4,0,6");
        s.moveModsIntoChains();
        assertEquals("[{\"kind\":\"crop\",\"on\":true,\"set\":\"0,4,0,6\"},{\"kind\":\"stamp\",\"on\":true,\"set\":\"bl\"}]",
            s.getString(Settings.KEY_VIDEO_MODS, null));
        assertEquals(null, s.getString("crop", null));
        // Once
        s.moveModsIntoChains();
        assertEquals(2, s.getString(Settings.KEY_VIDEO_MODS, "").split("kind").length - 1);
        s.putString("crop", "off");
        s.moveModsIntoChains();
        assertEquals(2, s.getString(Settings.KEY_VIDEO_MODS, "").split("kind").length - 1);
        assertEquals(null, s.getString("crop", null));
    }
}
