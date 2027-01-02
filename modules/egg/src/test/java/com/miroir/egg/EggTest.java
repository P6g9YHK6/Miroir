package com.miroir.egg;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.activity.ComponentActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class EggTest {

    private static void taps(View v, int n) {
        long t = SystemClock.uptimeMillis();
        for (int i = 0; i < n; i++, t += 300) {
            MotionEvent up = MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, 5, 5, 0);
            v.dispatchTouchEvent(up);
            up.recycle();
        }
    }

    private static boolean misted(ComponentActivity a) {
        ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
        for (int i = 0; i < decor.getChildCount(); i++) if (decor.getChildAt(i) instanceof Mist) return true;
        return false;
    }


    /** Off the map, and only the version hides it: seven taps there bring the mist. */
    @Test
    public void theVersionHidesIt() {
        Egg egg = new Egg();
        assertFalse(egg.onMap());
        ComponentActivity a = Robolectric.buildActivity(ComponentActivity.class).setup().get();
        TextView version = new TextView(a), other = new TextView(a);
        a.setContentView(version);
        egg.decorate("title", other);
        egg.decorate("version", version);
        taps(other, 7);
        assertFalse(misted(a));
        taps(version, 7);
        assertTrue(misted(a));
    }
}
