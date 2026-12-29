package com.miroir.plugin.pixelate;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;

import com.miroir.core.Effect;
import com.miroir.core.Overlay;
import com.miroir.core.PluginContext;
import com.miroir.core.VideoStep;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PixelateModTest {
    private static final PluginContext CONTEXT = new PluginContext() {
        @Override public String pluginId() { return "com.miroir.plugin.pixelate"; }
        @Override public Context context() { return RuntimeEnvironment.getApplication(); }
        @Override public String text(String name, Object... args) { return name; }
    };

    /** A 1000 by 500 picture that records what's asked of it. */
    private static final class Picture implements Overlay {
        final boolean effects;
        Effect effect;
        float[] area;
        Bitmap image;

        Picture(boolean effects) { this.effects = effects; }

        @Override public int width() { return 1000; }
        @Override public int height() { return 500; }

        @Override
        public void image(Object owner, Bitmap b, boolean fresh, float x, float y) {
            image = b;
            area = new float[]{x, y, b.getWidth(), b.getHeight()};
        }

        @Override
        public boolean effect(Effect e, float x, float y, float w, float h) {
            effect = e;
            area = new float[]{x, y, w, h};
            return effects;
        }
    }

    @Test
    public void runsItsShaderOverTheAreaWithItsBlock() {
        VideoStep s = new PixelateMod(CONTEXT).step();
        s.set("10,20,30,40,5");
        Picture p = new Picture(true);
        s.draw(p, 0);
        assertArrayEquals(new float[]{100, 100, 600, 200}, p.area, 0.001f);
        assertSame(PixelateMod.SHADER, p.effect.shader);
        // 5 % of the shorter side
        assertArrayEquals(new float[]{25}, p.effect.floats().get("uBlock"), 0.001f);
        assertNull(p.image);
    }

    @Test
    public void withoutEffectsTheAreaIsBlackNeverShown() {
        VideoStep s = new PixelateMod(CONTEXT).step();
        s.set("10,20,30,40,5");
        Picture p = new Picture(false);
        s.draw(p, 0);
        assertNotNull(p.image);
        assertArrayEquals(new float[]{100, 100, 600, 200}, p.area, 0.001f);
        assertEquals(Color.BLACK, p.image.getPixel(300, 100));
    }

    @Test
    public void keepsItsAreaAndBlockInBounds() {
        VideoStep s = new PixelateMod(CONTEXT).step();
        assertEquals("25,25,25,25,4", s.value());
        for (String bad : new String[]{"60,0,50,0,4", "0,0,0,0,0", "0,0,0,0,21", "1,2,3", "a,b,c,d,e", "-1,0,0,0,4"}) {
            s.set(bad);
            assertEquals(bad, "25,25,25,25,4", s.value());
        }
        s.set("0,0,0,0,1");
        assertEquals("0,0,0,0,1", s.value());
        s.levels(new int[]{0, 0, 50, 0, 1});
        s.levels(new int[]{99, 0, 50, 0, 40});
        // The left edge stops where something is left; the block at its most
        assertEquals("49,0,50,0,20", s.value());
        assertTrue(s.draws());
    }

    @Test
    public void theShaderIsValidGlslEs() throws Exception {
        File f = Files.createTempFile("pixelate", ".frag").toFile();
        Files.write(f.toPath(), ("#version 100\n" + PixelateMod.SHADER).getBytes());
        Process p;
        try {
            p = new ProcessBuilder("glslangValidator", f.getPath()).redirectErrorStream(true).start();
        } catch (java.io.IOException e) {
            assumeTrue("No glslangValidator", false);
            return;
        }
        String said = new String(p.getInputStream().readAllBytes());
        assertTrue(p.waitFor(30, TimeUnit.SECONDS));
        assertEquals(said, 0, p.exitValue());
    }
}
