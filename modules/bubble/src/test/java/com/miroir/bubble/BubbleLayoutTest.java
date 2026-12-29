package com.miroir.bubble;

import static com.miroir.core.CameraLayout.*;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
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

    // Two cameras, each 9:16 once upright, in an upright 720x1280 stream
    private static final float UP = 9 / 16f;

    @Test
    public void oneCameraAloneFillsThePicture() {
        float[][] r = BubbleLayout.at(INSTEAD, SIDE, false, 720, 1280, 0, 1, UP, UP);
        assertArrayEquals(new float[]{0, 0, 720, 1280, 0}, r[0], .01f);
        assertNull(r[1]);
    }

    @Test
    public void bubbleLayoutKeepsTheMainCameraWholeAndTheSecondInTheCorner() {
        float[][] r = BubbleLayout.at(INSTEAD, BUBBLE, true, 720, 1280, BOTTOM_RIGHT, MEDIUM, UP, UP);
        assertArrayEquals(new float[]{0, 0, 720, 1280, 0}, r[0], .01f);
        float[] b = BubbleLayout.bubble(720, 1280, BOTTOM_RIGHT, MEDIUM);
        assertArrayEquals(new float[]{b[0], b[1], b[2], b[3]}, new float[]{r[1][0], r[1][1], r[1][2], r[1][3]}, .01f);
        assertTrue("a bubble has round corners", r[1][4] > 0);
    }

    @Test
    public void sideBySideShowsEachCameraWholeInItsHalf() {
        float[][] r = BubbleLayout.at(INSTEAD, SIDE, true, 720, 1280, 0, 1, UP, UP);
        // 360 wide halves: each 9:16 camera is 360x640, centred top to bottom
        assertArrayEquals(new float[]{0, 320, 360, 640, 0}, r[0], .01f);
        assertArrayEquals(new float[]{360, 320, 360, 640, 0}, r[1], .01f);
    }

    @Test
    public void aboveAndBelowShowsEachCameraWholeInItsHalf() {
        float[][] r = BubbleLayout.at(INSTEAD, STACK, true, 720, 1280, 0, 1, UP, 16 / 9f);
        // 720x640 halves: the upright camera is 360x640 in the middle, the lying one 720x405 centred
        assertArrayEquals(new float[]{180, 0, 360, 640, 0}, r[0], .01f);
        assertArrayEquals(new float[]{0, 640 + (640 - 405) / 2f, 720, 405, 0}, r[1], .01f);
    }

    @Test
    public void overTheScreenTheTwoBubblesSitAcrossFromEachOther() {
        for (int corner = 0; corner < 4; corner++) {
            float[][] r = BubbleLayout.at(OVER, SIDE, true, 720, 1280, corner, MEDIUM, UP, UP);
            assertEquals("same edge", r[0][1], r[1][1], .01f);
            assertTrue("other side", Math.abs(r[0][0] - r[1][0]) > r[0][2]);
        }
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
}
