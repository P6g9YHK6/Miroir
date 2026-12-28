package com.miroir.core;

import android.content.Context;

import java.util.Map;

/**
 * ONVIF (Profile S and the parts NVRs use): found on the network, added as a camera, told of
 * motion, and allowed to drive the light, focus and zoom if the phone says so. Its SOAP comes in
 * on the web port.
 */
public interface OnvifCamera extends Target {
    String CONTENT_TYPE = "application/soap+xml; charset=utf-8";

    /** Answers discovery on the networks the phone has, for NVRs to find it. */
    void start(Context context, String deviceId, String model, boolean https, int port);

    /** Stops answering discovery. */
    void stop();

    /**
     * One SOAP request. {@code host} is what the client called the phone (its Host header), so
     * the addresses given back are ones it can reach.
     */
    Response handle(String path, String body, Map<String, String> headers, String host, String clientKey, Device device);

    /** Motion started or ended, for the NVRs subscribed. */
    void motion(boolean on, long nowMs);

    /** The stream ended: subscriptions go, NVRs subscribe again. */
    void clear();

    /** How long an event pull may wait for news before it answers. */
    long pullWaitMs();

    final class Response {
        public final int status;
        public final String body;

        public Response(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    /** What ONVIF says about the stream, and what an NVR may change. */
    interface Device {
        /** "http" or "https". */
        String scheme();
        int httpPort();
        /** RTSP is on, on the web port. */
        boolean rtsp();
        /** True while the stream is in H.264 (always with RTSP on). */
        boolean h264();
        int width();
        int height();
        int fps();
        int quality();
        int bitrateKbps();
        /** The H.264 profile_idc, or 0 if not known yet. */
        int h264Profile();
        /** Who may watch, or null if anyone may. */
        Login login();
        AuthLimiter limiter();
        String deviceId();
        String model();
        String version();

        // ---- What an NVR may do: all off unless the phone says so ----

        /** "Let the NVR control the camera" is on: imaging and zoom are offered. */
        default boolean nvrControl() { return false; }
        /** Motion detection is on: the events service is offered. */
        default boolean motionDetection() { return false; }
        /** Starts the stream again, as the camera's "reboot". */
        default void restart() {}
        /** An NVR set the clock: the phone keeps its own, and notes who is syncing it. */
        default void clockSynced() {}
        /** Home Assistant's Wiper switch: a privacy pause of the stream and of motion detection. */
        default void setPaused(boolean on) {}
        /** A camera is in the stream, so torch, focus and zoom mean something. */
        default boolean cameraOn() { return false; }
        default boolean torch() { return false; }
        /** False if the lens has no light. */
        default boolean setTorch(boolean on) { return false; }
        default boolean autoFocus() { return true; }
        default void setAutoFocus(boolean on) {}
        /** The zoom, 0 (widest) to 1 (closest). */
        default float zoom() { return 0; }
        default void setZoom(float z) {}
        /** Zooms at {@code speed} of the whole range a second (negative: out), for at most {@code ms}. */
        default void zoomMove(float speed, long ms) {}
        default void zoomStop() {}
    }

}
