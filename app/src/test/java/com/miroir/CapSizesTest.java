package com.miroir;

import com.miroir.core.Cut;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.assertArrayEquals;

/** The stream's size when the chain cuts the screen. */
public class CapSizesTest {

    private boolean oldSizePx;
    private int oldPercent;

    @Before
    public void fullSize() throws Exception {
        oldSizePx = (boolean) field("sizePx").get(null);
        oldPercent = (int) field("sizePercent").get(null);
        field("sizePx").set(null, false);
        field("sizePercent").set(null, 100);
    }

    @After
    public void restore() throws Exception {
        field("sizePx").set(null, oldSizePx);
        field("sizePercent").set(null, oldPercent);
    }

    private static Field field(String name) throws Exception {
        Field f = MiroirService.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @Test
    public void withoutCutTheScreenIsTheStream() {
        assertArrayEquals(new int[]{1080, 2400, 1080, 2400}, MiroirService.capSizes(1080, 2400, Cut.NONE));
    }

    @Test
    public void theRestKeepsItsSharpness() {
        // Status bar and navigation bar off a portrait phone: fewer pixels, none of them smaller
        int[] s = MiroirService.capSizes(1080, 2400, Cut.of(0, 5, 0, 5));
        assertArrayEquals(new int[]{1080, 2160, 1080, 2400}, s);
        // A half of an unfolded phone
        s = MiroirService.capSizes(2208, 1840, Cut.of(0, 0, 50, 0));
        assertArrayEquals(new int[]{1104, 1840, 2208, 1840}, s);
    }

    @Test
    public void halfSizeDrawsTheScreenAtHalfToo() throws Exception {
        field("sizePercent").set(null, 50);
        assertArrayEquals(new int[]{540, 1080, 540, 1200}, MiroirService.capSizes(1080, 2400, Cut.of(0, 5, 0, 5)));
    }
}
