package com.miroir.camera;

import android.os.Looper;
import android.util.Size;

import com.miroir.core.Camera;
import com.miroir.core.CameraControl;
import com.miroir.core.Control;
import com.miroir.core.Modules;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/** Light, focus and zoom as viewers and NVRs set them, on fake cameras. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CameraControlsTest {
    /** A camera that keeps what it was last told. */
    static final class FakeFeed implements Camera.Feed {
        final boolean light;
        boolean torch, autoFocus;
        float zoom = -1;
        int told;

        FakeFeed(boolean light) { this.light = light; }

        @Override public void setFps(int fps) {}
        @Override public boolean sideways() { return false; }
        @Override public Size size(int longEdge) { return new Size(longEdge, longEdge); }
        @Override public Camera.Lens lens() { return null; }
        @Override public void setOnFail(Runnable r) {}
        @Override public void open() {}
        @Override public boolean hasTorch() { return light; }
        @Override public void setControls(boolean torch, boolean autoFocus, float zoom) {
            this.torch = torch;
            this.autoFocus = autoFocus;
            this.zoom = zoom;
            told++;
        }
        @Override public float[] zoomRange() { return new float[]{1, 10}; }
        @Override public void close() {}
    }

    private CameraControl controls;
    private int changes;

    @Before
    public void setUp() {
        Modules.install(Collections.singletonList(new CameraControls()));
        controls = Control.find(CameraControl.class);
        controls.reset();
        controls.setFeeds(null, null);
        changes = 0;
        controls.setListener(() -> changes++);
    }

    @After
    public void tearDown() {
        controls.zoomStop();
        controls.setListener(null);
        Control.allow("browsers", false);
        Control.allow("onvif", false);
    }

    private static void idle(long ms) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); }

    @Test
    public void itIsTheCameraControlBox() {
        assertEquals("camera-control", controls.id());
        assertEquals("camera", controls.drives());
    }

    @Test
    public void zoomIsKeptBetweenWidestAndClosest() {
        FakeFeed f = new FakeFeed(true);
        controls.setFeeds(f, null);
        controls.setZoom(.4f);
        assertEquals(.4f, controls.zoom(), 0);
        assertEquals(.4f, f.zoom, 0);
        controls.setZoom(7);
        assertEquals(1f, f.zoom, 0);
        controls.setZoom(-2);
        assertEquals(0f, f.zoom, 0);
        controls.setZoom(Float.NaN);
        assertEquals(0f, controls.zoom(), 0);
    }

    @Test
    public void zoomMovesAtItsSpeedForItsTime() {
        FakeFeed f = new FakeFeed(false);
        controls.setFeeds(f, null);
        controls.zoomMove(.5f, 1000);
        idle(2000);
        // Half the range a second for a second
        assertEquals(.5f, controls.zoom(), .03f);
        assertEquals(controls.zoom(), f.zoom, 0);
        float at = controls.zoom();
        controls.zoomMove(-1, 100);
        idle(1000);
        assertEquals(at - .1f, controls.zoom(), .03f);
    }

    @Test
    public void zoomMoveStopsAtTheEnds() {
        controls.setFeeds(new FakeFeed(false), null);
        controls.zoomMove(1, 60_000);
        idle(3000);
        assertEquals(1f, controls.zoom(), 0);
        int told = changes;
        idle(3000);
        assertEquals(told, changes);
        controls.zoomMove(-4, 60_000);
        idle(1000);
        assertEquals(0f, controls.zoom(), 0);
    }

    @Test
    public void zoomStopAndSetZoomEndAMove() {
        controls.setFeeds(new FakeFeed(false), null);
        controls.zoomMove(1, 60_000);
        idle(200);
        controls.zoomStop();
        float at = controls.zoom();
        assertTrue(at > 0 && at < 1);
        idle(1000);
        assertEquals(at, controls.zoom(), 0);
        controls.zoomMove(1, 60_000);
        controls.setZoom(.2f);
        idle(1000);
        assertEquals(.2f, controls.zoom(), 0);
    }

    @Test
    public void theLightNeedsALensWithOne() {
        FakeFeed front = new FakeFeed(false);
        controls.setFeeds(front, null);
        assertFalse(controls.setTorch(true));
        assertFalse(controls.torch());
        assertFalse(front.torch);
        // Turning it off is always fine
        assertTrue(controls.setTorch(false));
    }

    @Test
    public void withoutACameraTheLightStaysOff() {
        assertFalse(controls.setTorch(true));
        assertFalse(controls.setTorch(false));
        assertFalse(controls.torch());
    }

    @Test
    public void theLightGoesToTheCameraThatHasOne() {
        FakeFeed front = new FakeFeed(false), back = new FakeFeed(true);
        controls.setFeeds(front, back);
        assertTrue(controls.setTorch(true));
        assertTrue(controls.torch());
        assertFalse(front.torch);
        assertTrue(back.torch);
        // The main camera first when both have one
        FakeFeed main = new FakeFeed(true), second = new FakeFeed(true);
        controls.setFeeds(main, second);
        assertTrue(main.torch);
        assertFalse(second.torch);
        assertTrue(controls.setTorch(false));
        assertFalse(main.torch);
    }

    @Test
    public void autofocusTurnsOffAndOn() {
        FakeFeed f = new FakeFeed(false);
        controls.setFeeds(f, null);
        assertTrue(controls.autoFocus());
        assertTrue(f.autoFocus);
        controls.setAutoFocus(false);
        assertFalse(controls.autoFocus());
        assertFalse(f.autoFocus);
        controls.setAutoFocus(true);
        assertTrue(f.autoFocus);
    }

    @Test
    public void theSecondCameraStaysWideAndFocused() {
        FakeFeed main = new FakeFeed(false), second = new FakeFeed(false);
        controls.setFeeds(main, second);
        controls.setAutoFocus(false);
        controls.setZoom(.7f);
        assertEquals(.7f, main.zoom, 0);
        assertFalse(main.autoFocus);
        assertEquals(0f, second.zoom, 0);
        assertTrue(second.autoFocus);
    }

    @Test
    public void eachChangeIsTold() {
        controls.setFeeds(new FakeFeed(true), null);
        int before = changes;
        controls.setTorch(true);
        controls.setAutoFocus(false);
        controls.setZoom(.5f);
        assertEquals(before + 3, changes);
    }

    @Test
    public void whatWasSetLastsOnlyAsLongAsTheStream() {
        FakeFeed f = new FakeFeed(true);
        controls.setFeeds(f, null);
        controls.setTorch(true);
        controls.setAutoFocus(false);
        controls.setZoom(.6f);
        controls.reset();
        assertFalse(controls.torch());
        assertTrue(controls.autoFocus());
        assertEquals(0f, controls.zoom(), 0);
        controls.setFeeds(f, null);
        assertFalse(f.torch);
        assertTrue(f.autoFocus);
        assertEquals(0f, f.zoom, 0);
    }

    @Test
    public void onlyAllowedSourcesReachTheCamera() throws Exception {
        FakeFeed f = new FakeFeed(true);
        controls.setFeeds(f, null);
        JSONObject m = new JSONObject("{\"torch\":true,\"focus\":false,\"zoom\":0.5}");
        Control.allow("browsers", false);
        assertNull(Control.to("browsers", CameraControl.class));
        CameraControl.fromViewer(Control.to("browsers", CameraControl.class), m);
        assertFalse(f.torch);
        assertTrue(f.autoFocus);
        assertEquals(0f, f.zoom, 0);
        // Each source has its own switch
        Control.allow("onvif", true);
        assertNull(Control.to("browsers", CameraControl.class));
        assertSame(controls, Control.to("onvif", CameraControl.class));
        Control.allow("browsers", true);
        CameraControl.fromViewer(Control.to("browsers", CameraControl.class), m);
        assertTrue(f.torch);
        assertFalse(f.autoFocus);
        assertEquals(.5f, f.zoom, 0);
    }

    @Test
    public void aViewerChangesOnlyWhatItSends() throws Exception {
        FakeFeed f = new FakeFeed(true);
        controls.setFeeds(f, null);
        controls.setZoom(.3f);
        int told = f.told;
        CameraControl.fromViewer(controls, new JSONObject("{\"pause\":true,\"swap\":true}"));
        assertEquals(told, f.told);
        CameraControl.fromViewer(controls, new JSONObject("{\"focus\":false}"));
        assertEquals(.3f, f.zoom, 0);
        assertFalse(f.torch);
        assertFalse(f.autoFocus);
    }

    @Test
    public void theViewerPagesGetTheCameraState() throws Exception {
        String json = CameraControl.json(true, false, true, true, false, .123456f, new float[]{1, 10});
        JSONObject j = new JSONObject(json);
        List<String> keys = new ArrayList<>();
        for (java.util.Iterator<String> it = j.keys(); it.hasNext(); ) keys.add(it.next());
        Collections.sort(keys);
        assertEquals("[focus, light, on, torch, two, type, zmax, zmin, zoom]", keys.toString());
        assertEquals("camera", j.getString("type"));
        assertTrue(j.getBoolean("on"));
        assertFalse(j.getBoolean("two"));
        assertTrue(j.getBoolean("torch"));
        assertTrue(j.getBoolean("light"));
        assertFalse(j.getBoolean("focus"));
        assertTrue(json.contains("\"zoom\":0.1235,\"zmin\":1.00,\"zmax\":10.00"));
    }

    @Test
    public void theStateIsWrittenTheSameInEveryLanguage() {
        java.util.Locale was = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.FRANCE);
            assertTrue(CameraControl.json(false, false, false, false, true, .5f, new float[]{1.5f, 30})
                .endsWith("\"zoom\":0.5000,\"zmin\":1.50,\"zmax\":30.00}"));
        } finally {
            java.util.Locale.setDefault(was);
        }
    }
}
