package com.miroir;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.util.Size;

import com.miroir.core.Camera;
import com.miroir.core.CameraControl;
import com.miroir.core.Control;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** The phone's own Light button and notification action: only with a camera that has a light. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MiroirServiceLightTest {
    private MiroirService service;
    private CameraControl controls;

    static final class FakeFeed implements Camera.Feed {
        final boolean light;
        boolean torch;
        FakeFeed(boolean light) { this.light = light; }
        @Override public void setFps(int fps) {}
        @Override public boolean sideways() { return false; }
        @Override public Size size(int longEdge) { return new Size(longEdge, longEdge); }
        @Override public Camera.Lens lens() { return null; }
        @Override public void setOnFail(Runnable r) {}
        @Override public void open() {}
        @Override public boolean hasTorch() { return light; }
        @Override public void setControls(boolean torch, boolean autoFocus, float zoom) { this.torch = torch; }
        @Override public float[] zoomRange() { return new float[]{1, 1}; }
        @Override public void close() {}
    }

    @Before
    public void setUp() throws Exception {
        service = org.robolectric.Robolectric.buildService(MiroirService.class).get();
        service.installModules();
        controls = Control.find(CameraControl.class);
        // Miroir Light has no camera
        Assume.assumeTrue(controls != null);
        controls.reset();
        set("running", true);
    }

    @After
    public void tearDown() throws Exception {
        if (controls == null) return;
        controls.reset();
        controls.setFeeds(null, null);
        set("running", false);
        call("refreshLight");
    }

    private void camera(FakeFeed feed) throws Exception {
        set("camera", feed);
        set("cameraLight", feed != null && feed.light);
        controls.setFeeds(feed, null);
        call("refreshLight");
    }

    @Test
    public void aCameraWithALightIsOfferedAndSwitched() throws Exception {
        FakeFeed feed = new FakeFeed(true);
        camera(feed);
        assertTrue(MiroirService.lightOffered());
        assertFalse(MiroirService.lightOn());
        assertArrayEquals(new String[]{"Stop", "Pause", "Light on"}, actions());

        call("toggleLight");
        assertTrue(feed.torch);
        assertTrue(MiroirService.lightOn());
        assertArrayEquals(new String[]{"Stop", "Pause", "Light off"}, actions());

        call("toggleLight");
        assertFalse(feed.torch);
        assertFalse(MiroirService.lightOn());
    }

    @Test
    public void noLightNoButton() throws Exception {
        camera(new FakeFeed(false));
        assertFalse(MiroirService.lightOffered());
        call("toggleLight");
        assertFalse(MiroirService.lightOn());
        assertArrayEquals(new String[]{"Stop", "Pause"}, actions());

        // The screen alone
        camera(null);
        assertFalse(MiroirService.lightOffered());
        assertArrayEquals(new String[]{"Stop", "Pause"}, actions());
    }

    @Test
    public void theLightGoesOffWithTheCamera() throws Exception {
        FakeFeed feed = new FakeFeed(true);
        camera(feed);
        call("toggleLight");
        assertTrue(feed.torch);

        call("stopCamera");
        assertFalse(feed.torch);
        assertFalse(MiroirService.lightOffered());
        assertFalse(MiroirService.lightOn());

        // And the next camera doesn't light up by itself
        FakeFeed next = new FakeFeed(true);
        camera(next);
        assertFalse(next.torch);
        assertFalse(MiroirService.lightOn());
    }

    private String[] actions() throws Exception {
        Method m = MiroirService.class.getDeclaredMethod("buildNotification", int.class);
        m.setAccessible(true);
        Notification n = (Notification) m.invoke(service, 8080);
        String[] titles = new String[n.actions.length];
        for (int i = 0; i < titles.length; i++) titles[i] = n.actions[i].title.toString();
        return titles;
    }

    private void set(String name, Object value) throws Exception {
        Field f = MiroirService.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(service, value);
    }

    private void call(String name) throws Exception {
        Method m = MiroirService.class.getDeclaredMethod(name);
        m.setAccessible(true);
        m.invoke(service);
    }
}
