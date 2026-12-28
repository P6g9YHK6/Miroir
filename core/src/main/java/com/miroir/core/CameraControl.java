package com.miroir.core;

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
}
