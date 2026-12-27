package com.miroir.camera;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class CameraZoomTest {
    /** Each zoom step multiplies, so the first ones from Home Assistant don't jump to 4x. */
    @Test
    public void zoomStepsMultiply() {
        assertEquals(1f, CameraFeed.zoomRatio(1, 30, 0), 1e-4);
        assertEquals(30f, CameraFeed.zoomRatio(1, 30, 1), 1e-3);
        assertEquals(1.405f, CameraFeed.zoomRatio(1, 30, .1f), .01);
        assertEquals(5.48f, CameraFeed.zoomRatio(1, 30, .5f), .01);
        assertEquals(30f, CameraFeed.zoomRatio(1, 30, 2), 1e-3);
    }

    @Test public void cameraRunsNoFasterThanTheStream() {
        int[][] ranges = {{15, 15}, {7, 30}, {30, 30}, {15, 30}, {60, 60}};
        assertArrayEquals(new int[]{15, 15}, CameraFeed.fpsRange(ranges, 10));
        // The lowest floor among the slowest that reach it: longer exposures in the dark
        assertArrayEquals(new int[]{7, 30}, CameraFeed.fpsRange(ranges, 24));
        assertArrayEquals(new int[]{60, 60}, CameraFeed.fpsRange(ranges, 45));
        assertNull(CameraFeed.fpsRange(ranges, 120));
    }
}
