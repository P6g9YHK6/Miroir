package com.miroir;

import android.content.Context;

import com.miroir.core.Module;
import com.miroir.core.VideoMod;
import com.miroir.core.VideoStep;
import com.miroir.pluginhost.Plugins;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PixelatePluginTest {
    private final Context c = RuntimeEnvironment.getApplication();

    @After
    public void tearDown() { Plugins.forget(); }

    @Test
    public void installedFromTheRepositoryItIsAVideoModThatDraws() throws Exception {
        Module m = PluginTestRepo.find(PluginTestRepo.install(c, "com.miroir.plugin.pixelate"), "pixelate");
        assertTrue(m instanceof VideoMod);
        assertEquals("Pixelate", ((VideoMod) m).name(c));
        VideoStep s = ((VideoMod) m).step();
        assertTrue(s.draws());
        assertEquals("50 % by 50 %, blocks 4 %", s.summary(c));
        assertArrayEquals(new String[]{"Left", "Top", "Right", "Bottom", "Block"}, s.levelNames(c));
    }
}
