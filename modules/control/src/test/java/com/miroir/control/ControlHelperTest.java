package com.miroir.control;

import android.view.KeyEvent;
import android.view.MotionEvent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ControlHelperTest {

    private final ControlHelper.TouchState touches = new ControlHelper.TouchState();

    @Test
    public void twoFingersBecomeOneGesture() {
        MotionEvent e = touches.next(InputBackend.DOWN, 900, 10, 20, 100);
        assertEquals(MotionEvent.ACTION_DOWN, e.getActionMasked());
        e = touches.next(InputBackend.DOWN, -7, 30, 40, 110);
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, e.getActionMasked());
        assertEquals(1, e.getActionIndex());
        assertEquals(2, e.getPointerCount());
        assertEquals("small ids whatever the browser sent", 1, e.getPointerId(1));
        e = touches.next(InputBackend.MOVE, -7, 31, 41, 120);
        assertEquals(MotionEvent.ACTION_MOVE, e.getActionMasked());
        assertEquals(31, e.getX(1), 0);
        assertEquals(10, e.getX(0), 0);
        e = touches.next(InputBackend.UP, 900, 10, 20, 130);
        assertEquals(MotionEvent.ACTION_POINTER_UP, e.getActionMasked());
        assertEquals(0, e.getActionIndex());
        e = touches.next(InputBackend.MOVE, -7, 32, 42, 140);
        assertEquals("a finger keeps its id when another lifts", 1, e.getPointerId(0));
        e = touches.next(InputBackend.UP, -7, 32, 42, 150);
        assertEquals(MotionEvent.ACTION_UP, e.getActionMasked());
        assertEquals(100, e.getDownTime());
    }

    @Test
    public void cancelEndsEverythingAndStrayFingersAreIgnored() {
        assertNull(touches.next(InputBackend.MOVE, 1, 0, 0, 0));
        assertNull(touches.next(InputBackend.UP, 1, 0, 0, 0));
        assertNull(touches.cancel(0));
        touches.next(InputBackend.DOWN, 1, 0, 0, 0);
        touches.next(InputBackend.DOWN, 2, 0, 0, 0);
        assertNull("already down", touches.next(InputBackend.DOWN, 2, 0, 0, 0));
        assertEquals(MotionEvent.ACTION_CANCEL, touches.next(InputBackend.CANCEL, 1, 0, 0, 5).getActionMasked());
        assertNull(touches.next(InputBackend.UP, 2, 0, 0, 6));
        assertEquals(MotionEvent.ACTION_DOWN, touches.next(InputBackend.DOWN, 2, 0, 0, 7).getActionMasked());
    }

    @Test
    public void browserKeysHaveAndroidCodes() {
        assertEquals(KeyEvent.KEYCODE_A, ControlHelper.keyCode("a"));
        assertEquals(KeyEvent.KEYCODE_Z, ControlHelper.keyCode("Z"));
        assertEquals(KeyEvent.KEYCODE_7, ControlHelper.keyCode("7"));
        assertEquals(KeyEvent.KEYCODE_F12, ControlHelper.keyCode("F12"));
        assertEquals(KeyEvent.KEYCODE_MOVE_HOME, ControlHelper.keyCode("Home"));
        for (String other : new String[]{"", "\u00e9", "F13", "Power"}) {
            assertEquals(other, KeyEvent.KEYCODE_UNKNOWN, ControlHelper.keyCode(other));
        }
    }

    @Test
    public void restoresBothRotationSettings() {
        assertEquals("settings put system user_rotation 3; settings put system accelerometer_rotation 1",
            ControlHelper.restoreRotation("1", "3"));
        assertEquals("settings put system user_rotation 0; settings put system accelerometer_rotation 0",
            ControlHelper.restoreRotation("0", "0"));
        assertEquals("settings put system accelerometer_rotation 0", ControlHelper.restoreRotation("null", "null"));
    }
}
