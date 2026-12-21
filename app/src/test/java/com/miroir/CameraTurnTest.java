package com.miroir;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** How far the camera's picture is turned, with the phone or fixed. */
public class CameraTurnTest {

    @Test
    public void uprightPhoneLeavesThePictureAlone() {
        // The camera already turned it for the lens's own angle: turning it again was the bug
        assertEquals(0, CameraFeed.turn(0, -1));
    }

    @Test
    public void withThePhoneItTurnsBackWhatTheScreenTurned() {
        assertEquals(270, CameraFeed.turn(90, -1));
        assertEquals(180, CameraFeed.turn(180, -1));
        assertEquals(90, CameraFeed.turn(270, -1));
    }

    @Test
    public void aFixedTurnIgnoresHowThePhoneIsHeld() {
        for (int display = 0; display < 360; display += 90) {
            for (int fixed = 0; fixed < 360; fixed += 90) assertEquals(fixed, CameraFeed.turn(display, fixed));
        }
    }
}
