package com.miroir.control;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** A spot on the stream, flipped or cropped, lands where it shows on the screen. */
public class PictureTest {
    @After
    public void reset() {
        ControlSession.setPicture(null);
        ControlSession.setFlip(false, false);
    }

    @Test
    public void touchesOnAFlippedPictureLandWhereTheyShow() {
        ControlSession.setFlip(true, false);
        assertEquals(.9f, ControlSession.screenX(.1f), 1e-4);
        assertEquals(.1f, ControlSession.screenY(.1f), 1e-4);
        ControlSession.setFlip(false, true);
        assertEquals(.1f, ControlSession.screenX(.1f), 1e-4);
        assertEquals(.9f, ControlSession.screenY(.1f), 1e-4);
        // With a crop, the part 10% to 80% across: the flipped picture is still the part shown
        ControlSession.setPicture(new float[]{.1f, .7f, .1f, .8f, .05f, .8f, .05f, .85f});
        ControlSession.setFlip(true, false);
        assertEquals(.80f, ControlSession.screenX(0), 1e-4);
        assertEquals(.10f, ControlSession.screenX(1), 1e-4);
    }
}
