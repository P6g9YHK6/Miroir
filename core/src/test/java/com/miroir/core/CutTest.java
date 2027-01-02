package com.miroir.core;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class CutTest {

    @Test
    public void nothingCutIsNone() {
        assertSame(Cut.NONE, Cut.of(0, 0, 0, 0));
        assertEquals("off", Cut.NONE.toString());
        assertEquals("0,4,0,6", Cut.of(0, 4, 0, 6).toString());
        assertEquals(Cut.of(1, 2, 3, 4), Cut.of(1, 2, 3, 4));
    }

    @Test
    public void placedToFillTheStream() {
        float[] r = Cut.of(0, 5, 0, 5).place(1080, 2160, 1080, 2400);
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
        picture = Cut.of(10, 5, 20, 15).picture(700, 1600, 1000, 2000);
        assertEquals(.10f, screenX(0), 1e-4);
        assertEquals(.80f, screenX(1), 1e-4);
        assertEquals(.45f, screenX(.5f), 1e-4);
        assertEquals(.05f, screenY(0), 1e-4);
        assertEquals(.85f, screenY(1), 1e-4);
    }

    @Test
    public void barsAroundThePartHoldAtTheEdge() {
        // A 70 by 80 part fitted into a square stream: bars left and right
        picture = Cut.of(10, 5, 20, 15).picture(1000, 1000, 100, 100);
        assertEquals(.10f, screenX(0), 1e-4);
        assertEquals(.10f, screenX(.0625f), 1e-4);
        assertEquals(.80f, screenX(1), 1e-4);
        assertEquals(.45f, screenX(.5f), 1e-4);
        assertEquals(.05f, screenY(0), 1e-4);
        assertEquals(.85f, screenY(1), 1e-4);
    }

    @Test
    public void noCutTouchesPassStraight() {
        picture = Cut.NONE.picture(1080, 2400, 1080, 2400);
        assertEquals(.37f, screenX(.37f), 1e-6);
        assertEquals(.91f, screenY(.91f), 1e-6);
    }

    private static VideoStep step(float[] crop, boolean flipX, int turn) {
        return new VideoStep() {
            @Override public String value() { return ""; }
            @Override public void set(String value) {}
            @Override public String summary(android.content.Context c) { return ""; }
            @Override public float[] crop() { return crop; }
            @Override public boolean flipX() { return flipX; }
            @Override public int turn() { return turn; }
        };
    }

    /** Each cut cuts what the ones before it left; a flip or turn before one turns its edges round. */
    @Test
    public void cutsInTheChainCutOneAfterAnother() {
        assertSame(Cut.NONE, Cut.chain(Collections.emptyList()));
        Cut one = Cut.chain(Collections.singletonList(step(new float[]{0, .04f, 0, .06f}, false, 0)));
        assertEquals("0,4,0,6", one.toString());
        Cut two = Cut.chain(Arrays.asList(step(new float[]{.5f, 0, 0, 0}, false, 0), step(new float[]{.5f, 0, 0, 0}, false, 0)));
        assertEquals("75,0,0,0", two.toString());
        assertEquals(250, two.width(1000));
        assertEquals(1000, two.height(1000));
        // Mirrored first: its left is the screen's right
        Cut flipped = Cut.chain(Arrays.asList(step(null, true, 0), step(new float[]{.1f, 0, 0, 0}, false, 0)));
        assertEquals("0,0,10,0", flipped.toString());
        // Turned a quarter clockwise first: its left is the screen's bottom
        assertEquals(Cut.of(0, 0, 0, 25), Cut.chain(Arrays.asList(step(null, false, 90), step(new float[]{.25f, 0, 0, 0}, false, 0))));
    }

    /** Any step that cuts is a cut: not only the crop mod's. */
    @Test
    public void aStepThatIsNotACropCutsToo() {
        VideoStep other = step(new float[]{0, 0, .5f, 0}, false, 0);
        assertEquals(500, Cut.chain(Collections.singletonList(other)).width(1000));
    }

    @Test
    public void looksCombine() {
        assertEquals(Look.SWAP | Look.FLIP_X, Look.of(step(null, false, 90)));
        assertEquals(Look.FLIP_X | Look.FLIP_Y, Look.combine(Look.of(step(null, false, 90)), Look.of(step(null, false, 90))));
        assertEquals(0, Look.combine(Look.FLIP_X, Look.FLIP_X));
        // Flipped, then a quarter turn: the flip is on the other axis
        assertEquals(Look.SWAP | Look.FLIP_X | Look.FLIP_Y, Look.combine(Look.FLIP_X, Look.SWAP | Look.FLIP_X));
    }
}
