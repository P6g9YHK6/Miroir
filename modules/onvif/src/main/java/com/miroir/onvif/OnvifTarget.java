package com.miroir.onvif;

import android.content.Context;

import com.miroir.core.OnvifCamera;
import com.miroir.core.Part;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** ONVIF: discovery, the device, media, imaging, PTZ and events services, and motion for NVRs. */
public final class OnvifTarget implements OnvifCamera {
    private final int title;
    private final OnvifEvents events = new OnvifEvents();
    private WsDiscovery discovery;

    /** {@code title}: its name in the app's settings, a string resource of the app's. */
    public OnvifTarget(int title) { this.title = title; }

    @Override public String id() { return "onvif"; }
    @Override public String label() { return "ONVIF"; }
    /** NVRs move the zoom and switch the light, focus, date stamp and pause. */
    @Override public boolean controls() { return true; }
    @Override public int title() { return title; }

    /** RTSP when it's on, otherwise the HTTP stream (Onvif.streamUri). */
    @Override public Map<String, List<String>> plays() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("rtp", Arrays.asList("h264", "opus", "pcm"));
        m.put("mp4", Collections.singletonList("h264"));
        m.put("mjpeg", Collections.singletonList("jpeg"));
        return m;
    }

    /** It points NVRs at whichever of those the build has. */
    @Override public List<String> needs() { return Collections.emptyList(); }

    @Override public List<Part.Use> worksWith() {
        return Part.Use.list(new Part.Use("Agent DVR", "", true),
            new Part.Use("Blue Iris", "", false),
            new Part.Use("Home Assistant", "MJPEG or MP4", true));
    }

    @Override public synchronized void start(Context context, String deviceId, String model, boolean https, int port) {
        if (discovery != null) discovery.stop();
        discovery = new WsDiscovery(context, deviceId, https, port, model);
        discovery.start();
    }

    @Override public synchronized void stop() {
        if (discovery != null) discovery.stop();
        discovery = null;
    }

    @Override public Response handle(String path, String body, Map<String, String> headers, String host, String clientKey, Device d) {
        return Onvif.handle(path, body, headers, host, clientKey, d, events);
    }

    @Override public void motion(boolean on, long nowMs) { events.motion(on, nowMs); }

    @Override public void clear() { events.clear(); }

    @Override public long pullWaitMs() { return OnvifEvents.MAX_WAIT_MS; }

    @Override public void detach() { stop(); }
}
