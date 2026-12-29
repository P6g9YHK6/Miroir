package com.miroir;

import android.content.Context;

import com.miroir.core.Module;
import com.miroir.core.VideoMod;
import com.miroir.pluginhost.Plugins;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class HelloPluginTest {
    private final Context c = RuntimeEnvironment.getApplication();

    @After
    public void tearDown() { Plugins.forget(); }

    @Test
    public void installedFromTheRepositoryItIsAVideoModLikeAnyOther() throws Exception {
        List<Module> all = PluginTestRepo.install(c, "com.miroir.plugin.hello");
        Module hello = PluginTestRepo.find(all, "hello");
        assertTrue(hello instanceof VideoMod);
        // Its words are the app's, by name
        assertEquals("Hello", ((VideoMod) hello).name(c));
        assertEquals("Hello", ((VideoMod) hello).step().summary(c));
        assertTrue(((VideoMod) hello).step().draws());
        // After the built-in modules
        assertTrue(all.indexOf(hello) >= AppModules.create().size());
    }

    @Test
    @Config(qualifiers = "de")
    public void itSpeaksThePhonesLanguage() throws Exception {
        VideoMod hello = (VideoMod) PluginTestRepo.find(PluginTestRepo.install(c, "com.miroir.plugin.hello"), "hello");
        assertEquals("Hallo", hello.name(c));
    }

    @Test
    public void notAllowedNotLoaded() throws Exception {
        PluginTestRepo.install(c, "com.miroir.plugin.hello");
        Plugins.enable(c, false);
        Plugins.forget();
        assertNull(PluginTestRepo.find(AppModules.create(c), "hello"));
    }
}
