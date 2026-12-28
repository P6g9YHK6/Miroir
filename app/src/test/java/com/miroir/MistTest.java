package com.miroir;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Seven quick taps on the version bring the mist, fewer or slower ones don't. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MistTest {

    private static void tap(View v, long at) {
        MotionEvent down = MotionEvent.obtain(at, at, MotionEvent.ACTION_DOWN, 5, 5, 0);
        MotionEvent up = MotionEvent.obtain(at, at + 50, MotionEvent.ACTION_UP, 5, 5, 0);
        v.dispatchTouchEvent(down);
        v.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
    }

    private static boolean misted(MainActivity a) {
        ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
        for (int i = 0; i < decor.getChildCount(); i++) if (decor.getChildAt(i) instanceof com.miroir.egg.Mist) return true;
        return false;
    }

    @Test
    public void sevenQuickTaps() {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        MainActivity a = c.get();
        View version = a.findViewById(R.id.tv_version);
        long t = SystemClock.uptimeMillis();
        for (int i = 0; i < 6; i++) tap(version, t + i * 300);
        assertFalse("six taps are not enough", misted(a));
        tap(version, t + 6 * 300);
        assertTrue(misted(a));
        c.destroy();
    }

    @Test
    public void slowTapsStartOver() {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        MainActivity a = c.get();
        View version = a.findViewById(R.id.tv_version);
        long t = SystemClock.uptimeMillis();
        for (int i = 0; i < 10; i++) tap(version, t + i * 900);
        assertFalse(misted(a));
        c.destroy();
    }

    @Test
    public void theVersionIsNotAButton() {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        View version = c.get().findViewById(R.id.tv_version);
        assertFalse("screen readers should not announce a secret", version.isClickable());
        c.destroy();
    }

    @Test
    public void backLetsItGo() {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume().visible();
        MainActivity a = c.get();
        View version = a.findViewById(R.id.tv_version);
        long t = SystemClock.uptimeMillis();
        for (int i = 0; i < 7; i++) tap(version, t + i * 200);
        assertTrue(misted(a));
        a.getOnBackPressedDispatcher().onBackPressed();
        org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS);
        assertFalse(misted(a));
        assertEquals("Back went to the mist, not the app's pages", false, a.isFinishing());
        c.destroy();
    }
}
