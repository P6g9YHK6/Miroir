package com.miroir.onvif;

import android.content.Context;

import com.miroir.core.MotionSensor;
import com.miroir.core.OnvifCamera;
import com.miroir.core.Part;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** ONVIF: discovery, the device, media, imaging, PTZ and events services, and motion for NVRs. */
public final class OnvifTarget implements OnvifCamera, MotionSensor {
    private final OnvifEvents events = new OnvifEvents();
    private final MotionDetector detector = new MotionDetector();
    private WsDiscovery discovery;


    @Override public String id() { return "onvif"; }
    /** Its settings under the names they always had; a push's also as push_ and its id. */
    @Override public java.util.List<com.miroir.core.Setting> settings() { return java.util.Arrays.asList(com.miroir.core.Setting.toggle("onvif", null, false).hint("onvif_hint").view("switch_onvif"), com.miroir.core.Setting.status("add").view("tv_nvr_details").around("nvr_add_title", "nvr_add_discovery", "block_onvif"), com.miroir.core.Setting.who().view("slot_who_onvif")); }
    @Override public String label() { return "ONVIF"; }
    /** NVRs move the zoom and switch the light, focus, date stamp and pause. */
    @Override public boolean controls() { return true; }
    @Override public String title(android.content.Context c) { return com.miroir.core.Words.get(c, "onvif_label"); }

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

    // ---- Motion detection, fed by the app's compositor ----

    @Override public void setSensitivity(int s) { detector.setSensitivity(s); }
    @Override public void setHoldMs(long ms) { detector.setHoldMs(ms); }
    @Override public void reset() { detector.reset(); }
    @Override public boolean update(byte[] luma, int w, int h, long nowMs) { return detector.update(luma, w, h, nowMs); }
    @Override public boolean check(long nowMs) { return detector.check(nowMs); }
    @Override public boolean motion() { return detector.motion(); }
    @Override public float level() { return detector.level(); }
    @Override public float threshold() { return detector.threshold(); }
    @Override public int lowestSensitivityFor(float level) { return MotionDetector.sensitivityToCatch(level); }
}
