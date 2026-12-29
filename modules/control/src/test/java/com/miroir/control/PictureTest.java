package com.miroir.control;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** A spot on the stream, flipped, turned or cropped, lands where it shows on the screen. */
public class PictureTest {
    @After
    public void reset() {
        ControlSession.setPicture(null);
        ControlSession.setFlip(false, false, false);
    }

    @Test
    public void touchesOnAFlippedPictureLandWhereTheyShow() {
        ControlSession.setFlip(true, false, false);
        assertEquals(.9f, ControlSession.screenX(.1f, .1f), 1e-4);
        assertEquals(.1f, ControlSession.screenY(.1f, .1f), 1e-4);
        ControlSession.setFlip(false, true, false);
        assertEquals(.1f, ControlSession.screenX(.1f, .1f), 1e-4);
        assertEquals(.9f, ControlSession.screenY(.1f, .1f), 1e-4);
        // With a crop, the part 10% to 80% across: the flipped picture is still the part shown
        ControlSession.setPicture(new float[]{.1f, .7f, .1f, .8f, .05f, .8f, .05f, .85f});
        ControlSession.setFlip(true, false, false);
        assertEquals(.80f, ControlSession.screenX(0, .5f), 1e-4);
        assertEquals(.10f, ControlSession.screenX(1, .5f), 1e-4);
    }

    /** Turned 90° clockwise (swapped, then mirrored): the screen's top left shows at the stream's top right. */
    @Test
    public void touchesOnATurnedPictureLandWhereTheyShow() {
        ControlSession.setFlip(true, false, true);
        assertEquals(0, ControlSession.screenX(1, 0), 1e-4);
        assertEquals(0, ControlSession.screenY(1, 0), 1e-4);
        // The screen's top right is at the bottom right
        assertEquals(1, ControlSession.screenX(1, 1), 1e-4);
        assertEquals(0, ControlSession.screenY(1, 1), 1e-4);
        assertEquals(.25f, ControlSession.screenX(.9f, .25f), 1e-4);
        assertEquals(.1f, ControlSession.screenY(.9f, .25f), 1e-4);
    }
}
