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
        ControlSession.setPicture(Crop.NONE, 1, 1, 1, 1);
        ControlSession.setFlip(false, false);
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

    @Test
    public void touchesLandOnThePartShown() {
        ControlSession.setPicture(Crop.parse("10,5,20,15"), 700, 1600, 1000, 2000);
        assertEquals(.10f, ControlSession.screenX(0), 1e-4);
        assertEquals(.80f, ControlSession.screenX(1), 1e-4);
        assertEquals(.45f, ControlSession.screenX(.5f), 1e-4);
        assertEquals(.05f, ControlSession.screenY(0), 1e-4);
        assertEquals(.85f, ControlSession.screenY(1), 1e-4);
    }

    @Test
    public void touchesOnAFlippedPictureLandWhereTheyShow() {
        ControlSession.setFlip(true, false);
        assertEquals(.9f, ControlSession.screenX(.1f), 1e-4);
        assertEquals(.1f, ControlSession.screenY(.1f), 1e-4);
        ControlSession.setFlip(false, true);
        assertEquals(.1f, ControlSession.screenX(.1f), 1e-4);
        assertEquals(.9f, ControlSession.screenY(.1f), 1e-4);
        // With a crop: the flipped picture is still the part shown
        ControlSession.setPicture(Crop.parse("10,5,20,15"), 700, 1600, 1000, 2000);
        ControlSession.setFlip(true, false);
        assertEquals(.80f, ControlSession.screenX(0), 1e-4);
        assertEquals(.10f, ControlSession.screenX(1), 1e-4);
    }

    @Test
    public void barsAroundThePartHoldAtTheEdge() {
        // A 70 by 80 part fitted into a square stream: bars left and right
        ControlSession.setPicture(Crop.parse("10,5,20,15"), 1000, 1000, 100, 100);
        assertEquals(.10f, ControlSession.screenX(0), 1e-4);
        assertEquals(.10f, ControlSession.screenX(.0625f), 1e-4);
        assertEquals(.80f, ControlSession.screenX(1), 1e-4);
        assertEquals(.45f, ControlSession.screenX(.5f), 1e-4);
        assertEquals(.05f, ControlSession.screenY(0), 1e-4);
        assertEquals(.85f, ControlSession.screenY(1), 1e-4);
    }

    @Test
    public void noCropTouchesPassStraight() {
        ControlSession.setPicture(Crop.NONE, 1080, 2400, 1080, 2400);
        assertEquals(.37f, ControlSession.screenX(.37f), 1e-6);
        assertEquals(.91f, ControlSession.screenY(.91f), 1e-6);
    }
}
