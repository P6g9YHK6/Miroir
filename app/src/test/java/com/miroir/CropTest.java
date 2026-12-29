package com.miroir;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class CropTest {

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
    public void parsesWhatAdbSends() {
        assertSame(Crop.NONE, Crop.parse("off"));
        assertSame(Crop.NONE, Crop.parse("0,0,0,0"));
        assertEquals("0,4,0,6", Crop.parse(" 0, 4 ,0,6 ").toString());
        assertEquals(Crop.parse("1,2,3,4"), Crop.parse(Crop.parse("1,2,3,4").toString()));
    }

    @Test
    public void refusesWhatLeavesTooLittle() {
        assertNull(Crop.parse("91,0,0,0"));
        assertNull(Crop.parse("45,0,46,0"));
        assertNull(Crop.parse("-1,0,0,0"));
        assertNull(Crop.parse("1,2,3"));
        assertNull(Crop.parse("a,b,c,d"));
        assertNull(Crop.parse(null));
        assertEquals("45,0,45,0", Crop.parse("45,0,45,0").toString());
    }

    @Test
    public void withoutCropTheScreenIsTheStream() {
        assertArrayEquals(new int[]{1080, 2400, 1080, 2400}, MiroirService.capSizes(1080, 2400, Crop.NONE));
    }

    @Test
    public void theRestKeepsItsSharpness() {
        // Status bar and navigation bar off a portrait phone: fewer pixels, none of them smaller
        int[] s = MiroirService.capSizes(1080, 2400, Crop.parse("0,5,0,5"));
        assertArrayEquals(new int[]{1080, 2160, 1080, 2400}, s);
        // A half of an unfolded phone
        s = MiroirService.capSizes(2208, 1840, Crop.parse("0,0,50,0"));
        assertArrayEquals(new int[]{1104, 1840, 2208, 1840}, s);
    }

    @Test
    public void halfSizeDrawsTheScreenAtHalfToo() throws Exception {
        field("sizePercent").set(null, 50);
        assertArrayEquals(new int[]{540, 1080, 540, 1200}, MiroirService.capSizes(1080, 2400, Crop.parse("0,5,0,5")));
    }

    @Test
    public void placedToFillTheStream() {
        float[] r = Crop.parse("0,5,0,5").place(1080, 2160, 1080, 2400);
        assertEquals(0, r[0], .01);
        assertEquals(0, r[1], .01);
        assertEquals(1080, r[2], .01);
        assertEquals(2160, r[3], .01);
    }

    /** Where the remote control puts a spot on the stream: see modules/control. */
    private static float[] picture;

    private static float screenX(float x) { return Math.max(picture[2], Math.min(picture[3], picture[0] + x * picture[1])); }

    private static float screenY(float y) { return Math.max(picture[6], Math.min(picture[7], picture[4] + y * picture[5])); }

    @Test
    public void touchesLandOnThePartShown() {
        picture = Crop.parse("10,5,20,15").picture(700, 1600, 1000, 2000);
        assertEquals(.10f, screenX(0), 1e-4);
        assertEquals(.80f, screenX(1), 1e-4);
        assertEquals(.45f, screenX(.5f), 1e-4);
        assertEquals(.05f, screenY(0), 1e-4);
        assertEquals(.85f, screenY(1), 1e-4);
    }

    @Test
    public void barsAroundThePartHoldAtTheEdge() {
        // A 70 by 80 part fitted into a square stream: bars left and right
        picture = Crop.parse("10,5,20,15").picture(1000, 1000, 100, 100);
        assertEquals(.10f, screenX(0), 1e-4);
        assertEquals(.10f, screenX(.0625f), 1e-4);
        assertEquals(.80f, screenX(1), 1e-4);
        assertEquals(.45f, screenX(.5f), 1e-4);
        assertEquals(.05f, screenY(0), 1e-4);
        assertEquals(.85f, screenY(1), 1e-4);
    }

    @Test
    public void noCropTouchesPassStraight() {
        picture = Crop.NONE.picture(1080, 2400, 1080, 2400);
        assertEquals(.37f, screenX(.37f), 1e-6);
        assertEquals(.91f, screenY(.91f), 1e-6);
    }

    private static com.miroir.core.VideoStep step(float[] crop, boolean flipX) {
        return new com.miroir.core.VideoStep() {
            @Override public String value() { return ""; }
            @Override public void set(String value) {}
            @Override public String summary(android.content.Context c) { return ""; }
            @Override public float[] crop() { return crop; }
            @Override public boolean flipX() { return flipX; }
        };
    }

    /** Each crop cuts what the ones before it left; a flip before one turns its edges round. */
    @Test
    public void cropsInTheChainCutOneAfterAnother() {
        assertSame(Crop.NONE, Crop.chain(java.util.Collections.emptyList()));
        Crop one = Crop.chain(java.util.Collections.singletonList(step(new float[]{0, .04f, 0, .06f}, false)));
        assertEquals(Crop.parse("0,4,0,6").toString(), one.toString());
        Crop two = Crop.chain(java.util.Arrays.asList(step(new float[]{.5f, 0, 0, 0}, false), step(new float[]{.5f, 0, 0, 0}, false)));
        assertEquals("75,0,0,0", two.toString());
        assertEquals(250, two.width(1000));
        // Mirrored first: its left is the screen's right
        Crop flipped = Crop.chain(java.util.Arrays.asList(step(null, true), step(new float[]{.1f, 0, 0, 0}, false)));
        assertEquals("0,0,10,0", flipped.toString());
    }
}
