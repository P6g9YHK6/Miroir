package com.miroir;

import com.miroir.core.Modules;
import com.miroir.crop.CropMod;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Collections;

import static org.junit.Assert.assertEquals;

/** The old crop setting, read by the crop mod. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CropSettingTest {
    @Before
    public void withCrop() {
        Modules.forget();
        Modules.install(Collections.singletonList(new CropMod()));
    }

    @After
    public void tearDown() { Modules.forget(); }

    /** The old crop becomes a crop step first in the chain, where it cut the screen alone; "off" adds none. */
    @Test
    public void theCropMovesIntoTheChain() {
        Settings s = new Settings(RuntimeEnvironment.getApplication());
        s.putString(Settings.KEY_VIDEO_MODS, "[{\"kind\":\"stamp\",\"on\":true,\"set\":\"bl\"}]");
        s.putString(Settings.KEY_AUDIO_MODS, "[]");
        s.putString("crop", " 0, 4 ,0,6");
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
        // One that leaves too little adds none either
        s.putString("crop", "50,0,45,0");
        s.moveModsIntoChains();
        assertEquals(2, s.getString(Settings.KEY_VIDEO_MODS, "").split("kind").length - 1);
        assertEquals(null, s.getString("crop", null));
    }
}
