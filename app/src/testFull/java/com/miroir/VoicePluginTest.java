package com.miroir;

import android.content.Context;

import com.miroir.core.AudioMod;
import com.miroir.core.AudioStep;
import com.miroir.core.Module;
import com.miroir.pluginhost.Plugins;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class VoicePluginTest {
    private final Context c = RuntimeEnvironment.getApplication();

    @After
    public void tearDown() { Plugins.forget(); }

    @Test
    public void installedFromTheRepositoryItIsASoundModWithItsWords() throws Exception {
        List<Module> all = PluginTestRepo.install(c, "com.miroir.plugin.voice");
        Module voice = PluginTestRepo.find(all, "voice");
        assertTrue(voice instanceof AudioMod);
        assertEquals("Voice changer", ((AudioMod) voice).name(c));
        AudioStep step = ((AudioMod) voice).step();
        assertEquals("+4 semitones", step.summary(c));
        assertArrayEquals(new String[]{"Pitch"}, step.levelNames(c));
    }

    @Test
    @Config(sdk = 34, qualifiers = "de")
    public void itSpeaksTheAppsLanguage() throws Exception {
        Module voice = PluginTestRepo.find(PluginTestRepo.install(c, "com.miroir.plugin.voice"), "voice");
        assertEquals("Stimmverzerrer", ((AudioMod) voice).name(c));
    }
}
