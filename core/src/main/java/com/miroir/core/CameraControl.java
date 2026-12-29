package com.miroir.core;

import org.json.JSONObject;

import java.util.Locale;

/**
 * The camera's light, focus and zoom, for {@link Control}: kept while the stream runs and handed
 * to the cameras the service opens.
 */
public interface CameraControl extends Controller {
    @Override default String drives() { return "camera"; }

    /** The cameras open now, either may be null; {@code changed} runs after each change. */
    void setFeeds(Camera.Feed main, Camera.Feed second);

    /** Told after every change: the viewer pages show the camera's state. */
    void setListener(Runnable changed);

    boolean torch();

    /** False if no open camera has a light. */
    boolean setTorch(boolean on);

    boolean autoFocus();

    void setAutoFocus(boolean on);

    /** The zoom, 0 (widest) to 1 (closest). */
    float zoom();

    void setZoom(float z);

    /** Zooms at {@code speed} of the whole range a second (negative: out), for at most {@code ms}. */
    void zoomMove(float speed, long ms);

    void zoomStop();

    /** The stream ended: what was set lasts only as long as it. */
    void reset();

    /** A viewer's light, focus and zoom, the keys checked already; nothing when {@code c} is null. */
    static void fromViewer(CameraControl c, JSONObject m) {
        if (c == null) return;
        if (m.has("torch")) c.setTorch(m.optBoolean("torch"));
        if (m.has("focus")) c.setAutoFocus(m.optBoolean("focus"));
        if (m.has("zoom")) c.setZoom((float) m.optDouble("zoom"));
    }

    /** The camera's state for the viewer pages; {@code range} is the zoom ratios at 0 and 1. */
    static String json(boolean on, boolean two, boolean torch, boolean light, boolean focus, float zoom, float[] range) {
        return "{\"type\":\"camera\",\"on\":" + on + ",\"two\":" + two
            + ",\"torch\":" + torch + ",\"light\":" + light + ",\"focus\":" + focus
            + ",\"zoom\":" + String.format(Locale.ROOT, "%.4f", zoom)
            + ",\"zmin\":" + String.format(Locale.ROOT, "%.2f", range[0])
            + ",\"zmax\":" + String.format(Locale.ROOT, "%.2f", range[1]) + "}";
    }
}
