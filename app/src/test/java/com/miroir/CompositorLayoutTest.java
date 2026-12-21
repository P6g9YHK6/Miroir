package com.miroir;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Where the camera's bubble lands in the stream. */
public class CompositorLayoutTest {

    @Test
    public void bottomRightOfAnUprightStream() {
        float[] r = Compositor.bubble(720, 1280, Compositor.BOTTOM_RIGHT, Compositor.MEDIUM);
        float margin = 720 * .04f;
        assertEquals(720 * .3f, r[2], .01);
        // Upright bubble in an upright stream
        assertEquals(r[2] * 4 / 3, r[3], .01);
        assertEquals(720 - margin, r[0] + r[2], .01);
        assertEquals(1280 - margin, r[1] + r[3], .01);
    }

    @Test
    public void topLeftOfAWideStreamLiesDown() {
        float[] r = Compositor.bubble(1280, 720, Compositor.TOP_LEFT, Compositor.SMALL);
        assertEquals(720 * .04f, r[0], .01);
        assertEquals(720 * .04f, r[1], .01);
        assertTrue("wider than tall in a landscape stream", r[2] > r[3]);
    }

    @Test
    public void everySizeAndCornerStaysInside() {
        for (int corner = 0; corner < 4; corner++) {
            for (int size = Compositor.SMALL; size <= Compositor.LARGE; size++) {
                for (int[] wh : new int[][]{{576, 1280}, {1280, 576}, {1080, 1080}}) {
                    float[] r = Compositor.bubble(wh[0], wh[1], corner, size);
                    assertTrue(r[0] >= 0 && r[1] >= 0);
                    assertTrue(r[0] + r[2] <= wh[0] && r[1] + r[3] <= wh[1]);
                }
            }
        }
    }

    @Test
    public void largerSizesAreLarger() {
        float s = Compositor.bubble(720, 1280, 0, Compositor.SMALL)[2];
        float m = Compositor.bubble(720, 1280, 0, Compositor.MEDIUM)[2];
        float l = Compositor.bubble(720, 1280, 0, Compositor.LARGE)[2];
        assertTrue(s < m && m < l);
    }
}
