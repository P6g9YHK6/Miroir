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

/** The Picture page's source and lens reach the stream, and only with the permission. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CameraSourceTest {

    private static Settings settings() { return new Settings(RuntimeEnvironment.getApplication()); }

    private static CameraSource source(MainActivity a) {
        return new CameraSource(a, settings(), new CameraSource.Host() {
            @Override public void askCamera(androidx.core.util.Consumer<Boolean> then) { then.accept(true); }
            @Override public void changed() {}
            @Override public int color(int attr) { return 0; }
            @Override public boolean bubbles() { return settings().getString(Settings.KEY_VIDEO_MODS, "").contains("\"bubble\",\"on\":true"); }
            @Override public boolean secondBubble() { return false; }
            @Override public void bubble(boolean on, String value) {}
            @Override public void bubbleWords(String value) {}
            @Override public void turn(int degrees) {}
            @Override public boolean noPicture() { return false; }
            @Override public void pictureBack() {}
        });
    }

    @Test
    public void theScreenByDefault() {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        Intent i = new Intent();
        source(c.get()).putExtras(i);
        assertEquals(0, i.getIntExtra(MiroirService.EXTRA_CAMERA, -1));
        assertEquals("", i.getStringExtra(MiroirService.EXTRA_CAMERA_LENS2));
        assertEquals(View.GONE, c.get().findViewById(R.id.block_lens).getVisibility());
        assertTrue(c.get().findViewById(R.id.btn_source_screen).isSelected());
        c.destroy();
    }

    @Test
    public void aBubbleGoesToTheStreamWithTheLensPickedLast() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA);
        Settings s = settings();
        s.putString(Settings.KEY_VIDEO_MODS, "[{\"kind\":\"bubble\",\"on\":true,\"set\":\"tl large main\"}]");
        s.putBoolean(CameraSource.KEY_FRONT, true);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        Intent i = new Intent();
        source(c.get()).putExtras(i);
        assertEquals(Compositor.OVER, i.getIntExtra(MiroirService.EXTRA_CAMERA, -1));
        assertTrue(i.getBooleanExtra(MiroirService.EXTRA_CAMERA_FRONT, false));
        // The screen stays the source, and the lens row is the camera source's alone
        assertTrue(c.get().findViewById(R.id.btn_source_screen).isSelected());
        assertEquals(View.GONE, c.get().findViewById(R.id.block_lens).getVisibility());
        c.destroy();
    }

    @Test
    public void withoutThePermissionTheStreamGetsNoCamera() {
        settings().putInt(CameraSource.KEY_MODE, Compositor.INSTEAD);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        Intent i = new Intent();
        source(c.get()).putExtras(i);
        assertEquals(0, i.getIntExtra(MiroirService.EXTRA_CAMERA, -1));
        c.destroy();
    }

    @Test
    public void theCameraAsTheSourceShowsItsLens() {
        settings().putInt(CameraSource.KEY_MODE, Compositor.INSTEAD);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
        assertEquals(View.VISIBLE, c.get().findViewById(R.id.block_lens).getVisibility());
        assertEquals(View.VISIBLE, c.get().findViewById(R.id.tv_source_hint).getVisibility());
        assertTrue(c.get().findViewById(R.id.btn_source_camera).isSelected());
        assertFalse(c.get().findViewById(R.id.btn_source_screen).isSelected());
        c.destroy();
    }
}
