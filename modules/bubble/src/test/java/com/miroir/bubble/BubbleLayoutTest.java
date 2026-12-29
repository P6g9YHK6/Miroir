package com.miroir.bubble;

import static com.miroir.core.CameraLayout.*;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Where the camera's bubble lands in the stream. */
public class BubbleLayoutTest {

    @Test
    public void bottomRightOfAnUprightStream() {
        float[] r = BubbleLayout.bubble(720, 1280, BOTTOM_RIGHT, MEDIUM);
        float margin = 720 * .04f;
        assertEquals(720 * .3f, r[2], .01);
        // Upright bubble in an upright stream
        assertEquals(r[2] * 4 / 3, r[3], .01);
        assertEquals(720 - margin, r[0] + r[2], .01);
        assertEquals(1280 - margin, r[1] + r[3], .01);
    }

    @Test
    public void topLeftOfAWideStreamLiesDown() {
        float[] r = BubbleLayout.bubble(1280, 720, TOP_LEFT, SMALL);
        assertEquals(720 * .04f, r[0], .01);
        assertEquals(720 * .04f, r[1], .01);
        assertTrue("wider than tall in a landscape stream", r[2] > r[3]);
    }

    @Test
    public void everySizeAndCornerStaysInside() {
        for (int corner = 0; corner < 4; corner++) {
            for (int size = SMALL; size <= LARGE; size++) {
                for (int[] wh : new int[][]{{576, 1280}, {1280, 576}, {1080, 1080}}) {
                    float[] r = BubbleLayout.bubble(wh[0], wh[1], corner, size);
                    assertTrue(r[0] >= 0 && r[1] >= 0);
                    assertTrue(r[0] + r[2] <= wh[0] && r[1] + r[3] <= wh[1]);
                }
            }
        }
    }

    @Test
    public void largerSizesAreLarger() {
        float s = BubbleLayout.bubble(720, 1280, 0, SMALL)[2];
        float m = BubbleLayout.bubble(720, 1280, 0, MEDIUM)[2];
        float l = BubbleLayout.bubble(720, 1280, 0, LARGE)[2];
        assertTrue(s < m && m < l);
    }

    /** A bubble step keeps its corner, size and camera as one line, its words in any order. */
    @Test
    public void aBubbleStepKeepsItsSettingAsOneLine() {
        BubbleLayout.Bubble b = (BubbleLayout.Bubble) new BubbleLayout().step();
        assertEquals("br medium main", b.value());
        b.set("second tl");
        assertEquals("tl medium second", b.value());
        b.set("large nonsense");
        assertEquals("br large main", b.value());
        assertTrue(b.draws() && b.live());
    }

    /** With the phone unless a turn is written; picked in its own row. */
    @Test
    public void aBubbleKeepsItsOwnTurn() {
        BubbleLayout.Bubble b = (BubbleLayout.Bubble) new BubbleLayout().step();
        assertEquals(0, b.rowPicked(2));
        b.set("tr small main 90");
        assertEquals(90, b.turn);
        assertEquals("tr small main 90", b.value());
        assertEquals(2, b.rowPicked(2));
        b.rowPick(2, 1);
        assertEquals("tr small main 0", b.value());
        b.rowPick(2, 0);
        assertEquals("tr small main", b.value());
        b.set("second 270 bl");
        assertEquals("bl medium second 270", b.value());
        // The bubble turns itself alone: the chain's turn is a step of its own
        assertEquals(0, b.turn());
    }
}
