package com.miroir.plugin.hello;

import android.content.Context;
import android.graphics.Bitmap;

import org.robolectric.RuntimeEnvironment;

import com.miroir.core.Module;
import com.miroir.core.Overlay;
import com.miroir.core.PluginContext;
import com.miroir.core.VideoMod;
import com.miroir.core.VideoStep;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class HelloPluginTest {

    private static final PluginContext CONTEXT = new PluginContext() {
        @Override public String pluginId() { return "hello"; }
        @Override public Context context() { return RuntimeEnvironment.getApplication(); }
        @Override public String text(String name, Object... args) { return "[" + name + "]"; }
    };

    /** Records what a step draws, on a picture of the given size. */
    private static final class Picture implements Overlay {
        final int w, h;
        final List<Bitmap> images = new ArrayList<>();
        final List<Boolean> fresh = new ArrayList<>();
        Picture(int w, int h) { this.w = w; this.h = h; }
        @Override public int width() { return w; }
        @Override public int height() { return h; }
        @Override public void image(Object owner, Bitmap b, boolean f, float x, float y) { images.add(b); fresh.add(f); }
    }

    /** One video mod, its words from the app's strings by name. */
    @Test
    public void addsOneVideoMod() {
        List<Module> mods = new HelloPlugin().modules(CONTEXT);
        assertEquals(1, mods.size());
        VideoMod mod = (VideoMod) mods.get(0);
        assertEquals("hello", mod.id());
        assertEquals("[plugin_hello_name]", mod.name(null));
        assertEquals("[plugin_hello_words]", mod.step().summary(null));
    }

    /** The drawing is made once per picture size and reused until the size changes. */
    @Test
    public void drawsOncePerSize() {
        VideoStep step = ((VideoMod) new HelloPlugin().modules(CONTEXT).get(0)).step();
        assertTrue(step.draws());
        assertTrue(step.changed(0));
        Picture p = new Picture(1280, 720);
        step.draw(p, 0);
        assertFalse(step.changed(1));
        step.draw(p, 1);
        assertEquals(List.of(true, false), p.fresh);
        assertSame(p.images.get(0), p.images.get(1));
        step.draw(new Picture(640, 360), 2);
        Picture small = new Picture(640, 360);
        step.draw(small, 3);
        assertFalse("same size again", small.fresh.get(0));
    }
}
