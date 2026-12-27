package com.miroir;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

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
}
