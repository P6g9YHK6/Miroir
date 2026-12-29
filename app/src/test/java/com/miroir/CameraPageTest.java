package com.miroir;

import android.Manifest;
import android.content.Intent;
import android.view.View;

import org.robolectric.RuntimeEnvironment;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The Camera page's settings reach the stream, and only with the permission. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CameraPageTest {

    private static Settings settings() { return new Settings(RuntimeEnvironment.getApplication()); }

    private static CameraPage page(MainActivity a) {
        return new CameraPage(a, settings(), new CameraPage.Host() {
            @Override public void askCamera(androidx.core.util.Consumer<Boolean> then) { then.accept(true); }
            @Override public void changed() {}
            @Override public int color(int attr) { return 0; }
            @Override public boolean bubbles() { return settings().getString(Settings.KEY_VIDEO_MODS, "").contains("\"bubble\""); }
            @Override public void bubble(boolean on, String value, boolean second) {}
        });
    }

    @Test
    public void offByDefault() {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        Intent i = new Intent();
        page(c.get()).putExtras(i);
        assertEquals(0, i.getIntExtra(MiroirService.EXTRA_CAMERA, -1));
        assertEquals(View.GONE, c.get().findViewById(R.id.block_camera_options).getVisibility());
        c.destroy();
    }

    @Test
    public void placementGoesToTheStream() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA);
        Settings s = settings();
        s.putInt(CameraPage.KEY_MODE, Compositor.OVER);
        s.putInt(CameraPage.KEY_CORNER, Compositor.TOP_LEFT);
        s.putInt(CameraPage.KEY_SIZE, Compositor.LARGE);
        s.putBoolean(CameraPage.KEY_FRONT, true);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        Intent i = new Intent();
        CameraPage p = page(c.get());
        p.putExtras(i);
        assertEquals(Compositor.OVER, i.getIntExtra(MiroirService.EXTRA_CAMERA, -1));
        assertEquals(Compositor.TOP_LEFT, i.getIntExtra(MiroirService.EXTRA_CAMERA_CORNER, -1));
        assertEquals(Compositor.LARGE, i.getIntExtra(MiroirService.EXTRA_CAMERA_SIZE, -1));
        assertTrue(i.getBooleanExtra(MiroirService.EXTRA_CAMERA_FRONT, false));
        // Over the screen, the place is the bubble's, in the video composer
        assertTrue(settings().getString(Settings.KEY_VIDEO_MODS, "").contains("tl large main"));
        assertEquals(View.GONE, c.get().findViewById(R.id.block_camera_place).getVisibility());
        c.destroy();
    }

    @Test
    public void withoutThePermissionTheStreamGetsNoCamera() {
        settings().putInt(CameraPage.KEY_MODE, Compositor.INSTEAD);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        Intent i = new Intent();
        page(c.get()).putExtras(i);
        assertEquals(0, i.getIntExtra(MiroirService.EXTRA_CAMERA, -1));
        c.destroy();
    }

    @Test
    public void insteadHidesThePlacement() {
        settings().putInt(CameraPage.KEY_MODE, Compositor.INSTEAD);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        assertEquals(View.VISIBLE, c.get().findViewById(R.id.block_camera_options).getVisibility());
        assertEquals(View.GONE, c.get().findViewById(R.id.block_camera_place).getVisibility());
        assertFalse(((android.widget.RadioButton) c.get().findViewById(R.id.radio_camera_off)).isChecked());
        c.destroy();
    }
}
