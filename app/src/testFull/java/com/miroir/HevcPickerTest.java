package com.miroir;

import android.view.View;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** H.265 shows in the picker with its plugin on a phone whose encoder has video/hevc (the encoder check: HevcCodecTest). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class HevcPickerTest {
    @After
    public void tearDown() { com.miroir.pluginhost.Plugins.forget(); }

    private static int shown() throws Exception {
        java.util.List<com.miroir.core.Module> modules = PluginTestRepo.install(RuntimeEnvironment.getApplication(), "com.miroir.plugin.hevc");
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            // As the activity has them, whatever a test before left running; and a phone with the
            // encoder (MediaCodecList keeps the list it first read, so it's told here)
            com.miroir.core.Module hevc = PluginTestRepo.find(modules, "h265");
            java.lang.reflect.Field f = hevc.getClass().getDeclaredField("available");
            f.setAccessible(true);
            f.set(hevc, Boolean.TRUE);
            com.miroir.core.Modules.install(modules);
            c.get().refreshCodecViews();
            return c.get().findViewById(R.id.btn_codec_h265).getVisibility();
        } finally {
            c.destroy();
        }
    }

    @Test
    public void showsWhereThePhoneEncodesIt() throws Exception {
        assertEquals(View.VISIBLE, shown());
        assertTrue(MiroirService.codec(MiroirService.CODEC_H265) != null);
    }
}
