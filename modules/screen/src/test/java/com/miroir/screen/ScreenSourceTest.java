package com.miroir.screen;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import org.robolectric.RuntimeEnvironment;

import com.miroir.core.Tuned;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ScreenSourceTest {

    /** A refused capture is an error the service can show, never a null capture. */
    @Test
    public void refusedCaptureThrows() {
        Context c = RuntimeEnvironment.getApplication();
        try {
            new ScreenSource().open(c, Activity.RESULT_CANCELED, new Intent(), () -> {}, new Handler(Looper.getMainLooper()));
            fail("a cancelled answer gave a capture");
        } catch (IllegalStateException | SecurityException expected) {
            // Either way the caller gets a reason
        }
    }

    /** Only a new size needs a new capture. */
    @Test
    public void tunedBySize() {
        assertEquals(Tuned.SIZE, new ScreenSource().tuned());
    }
}
