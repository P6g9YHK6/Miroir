package com.miroir.camera;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.miroir.core.Camera;
import com.miroir.core.CameraControl;

/** The light, focus and zoom viewers and NVRs set, handed to the cameras; the light to whichever has one. */
public final class CameraControls implements CameraControl {
    private static final long ZOOM_STEP_MS = 50;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Camera.Feed feed, second;
    private volatile Runnable listener;
    private volatile boolean torch, autoFocus = true;
    private volatile float zoom, zoomSpeed;
    private volatile long zoomUntil;

    private final Runnable zoomStep = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            if (zoomSpeed == 0 || now >= zoomUntil) { zoomSpeed = 0; return; }
            zoom = clamp01(zoom + zoomSpeed * ZOOM_STEP_MS / 1000f);
            apply();
            if (zoom > 0 && zoom < 1) main.postDelayed(this, ZOOM_STEP_MS); else zoomSpeed = 0;
        }
    };

    @Override public String id() { return "camera-control"; }
    @Override public String label() { return "Camera control"; }
    @Override public String note() { return "zoom, focus, light"; }

    @Override public void setFeeds(Camera.Feed main, Camera.Feed second) {
        this.feed = main;
        this.second = second;
        apply();
    }

    @Override public void setListener(Runnable changed) { listener = changed; }

    @Override public boolean torch() { return torch; }

    @Override public boolean setTorch(boolean on) {
        if (feed == null || (on && light() == null)) return false;
        torch = on;
        apply();
        return true;
    }

    @Override public boolean autoFocus() { return autoFocus; }
    @Override public void setAutoFocus(boolean on) { autoFocus = on; apply(); }
    @Override public float zoom() { return zoom; }
    @Override public void setZoom(float z) { zoomStop(); zoom = clamp01(z); apply(); }

    @Override public void zoomMove(float speed, long ms) {
        main.removeCallbacks(zoomStep);
        zoomSpeed = speed;
        zoomUntil = SystemClock.uptimeMillis() + ms;
        main.post(zoomStep);
    }

    @Override public void zoomStop() {
        zoomSpeed = 0;
        main.removeCallbacks(zoomStep);
    }

    @Override public void reset() {
        zoomStop();
        torch = false;
        autoFocus = true;
        zoom = 0;
    }

    /** The camera with a light: the main one, else the second (a front camera seldom has one). */
    private Camera.Feed light() {
        Camera.Feed f = feed, f2 = second;
        return f != null && f.hasTorch() ? f : f2 != null && f2.hasTorch() ? f2 : null;
    }

    private void apply() {
        Camera.Feed f = feed, f2 = second, light = light();
        if (f != null) f.setControls(torch && light == f, autoFocus, zoom);
        if (f2 != null) f2.setControls(torch && light == f2, true, 0);
        Runnable l = listener;
        if (l != null) l.run();
    }

    private static float clamp01(float z) { return Float.isNaN(z) ? 0 : Math.max(0f, Math.min(1f, z)); }
}
