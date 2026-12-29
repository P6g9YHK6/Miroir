package com.miroir.core;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ModuleMapTest {
    private static Module access() {
        return new Access() {
            @Override public String id() { return "access"; }
            @Override public String label() { return "PIN, login"; }
            @Override public String note() { return "lockout, HTTPS"; }
            @Override public Answer check(Login l, String c, boolean p, String path, String q, java.util.Map<String, String> h) { return null; }
            @Override public boolean authorized(Login l, String q, java.util.Map<String, String> h) { return false; }
            @Override public AuthLimiter limiter() { return null; }
            @Override public boolean https() { return true; }
            @Override public javax.net.ssl.SSLSocketFactory selfSigned(boolean fresh) { return null; }
            @Override public javax.net.ssl.SSLSocketFactory imported(android.content.Context c) { return null; }
        };
    }

    private static Module controller(String id, String label, String drives, String note) {
        return new Controller() {
            @Override public String id() { return id; }
            @Override public String label() { return label; }
            @Override public String drives() { return drives; }
            @Override public String note() { return note; }
        };
    }

    private static Module app(String id, String label, boolean onMap) {
        return new AppFeature() {
            @Override public String id() { return id; }
            @Override public String label() { return label; }
            @Override public boolean onMap() { return onMap; }
        };
    }

    private static Part target(String id, String label, boolean access, boolean controls, String... plays) {
        Part p = Part.target(id, label, Part.Use.list(new Part.Use(label + " app", "", !id.equals("cast"))), plays);
        p.access = access;
        p.controls = controls;
        return p;
    }

    private static Part format(String id, String label, boolean pace, String... paths) {
        Part p = Part.format(id, label, paths);
        p.pace = pace;
        return p;
    }

    private static List<Part> build(boolean lanes) {
        List<Part> parts = new ArrayList<>();
        parts.add(tuned(Part.source("camera", "Camera", Part.PICTURE), Tuned.FRAME_RATE));
        parts.add(tuned(Part.source("screen", "Screen", Part.PICTURE), Tuned.SIZE));
        parts.add(Part.source("sound", "Sound", Part.SOUND));
        parts.add(Part.mod("gray", "Grayscale"));
        parts.add(tuned(Part.codec("h264", "H.264", Part.PICTURE), Tuned.QUALITY | Tuned.FRAME_RATE));
        parts.add(tuned(Part.codec("jpeg", "JPEG", Part.PICTURE), Tuned.QUALITY | Tuned.FRAME_RATE));
        parts.add(Part.codec("aac", "AAC", Part.SOUND));
        parts.add(format("mp4", "MP4", true, "/live.mp4", "h264,aac"));
        parts.add(format("mjpeg", "MJPEG", true, "/stream", "jpeg"));
        parts.add(format("rtp", "RTP", false, "rtsp://…/live", "h264,aac"));
        parts.add(target("cast", "Google Cast", false, false, "mp4", "h264,aac"));
        parts.add(target("browsers", "Browsers", true, true, "mp4", "h264,aac", "mjpeg", "jpeg"));
        parts.add(target("onvif", "ONVIF", true, true, "mp4", "h264", "rtp", "h264"));
        parts.add(target("rtsp", "RTSP", true, false, "rtp", "h264,aac"));
        if (lanes) {
            parts.add(Part.of(access(), null));
            parts.add(Part.of(controller("control", "Remote control", "screen", "accessibility, adb"), null));
            parts.add(Part.of(controller("camera-control", "Camera control", "camera", "zoom, focus, light"), null));
            parts.add(Part.of(app("mdns", "mDNS", true), null));
            parts.add(Part.of(app("presets", "presets", true), null));
        }
        return parts;
    }

    private static String draw(boolean lanes) throws Exception {
        String svg = new ModuleMap(build(lanes), path -> true).svg("A build");
        String out = System.getenv("MODULE_MAP_SCRATCH");
        if (out != null) Files.write(Paths.get(out + (lanes ? "" : "-plain") + ".svg"), svg.getBytes(StandardCharsets.UTF_8));
        return svg;
    }

    @Test
    public void drawsAccessAfterTheTargetsThatUseIt() throws Exception {
        String svg = draw(true);
        assertTrue(svg.contains("data-a=\"browsers\" data-b=\"access\""));
        assertTrue(svg.contains("data-a=\"rtsp\" data-b=\"access\""));
        assertFalse("Cast has its own way in", svg.contains("data-a=\"cast\" data-b=\"access\""));
        assertTrue(svg.contains("data-a=\"cast\" data-b=\"use-google-cast-app\""));
        assertTrue(svg.contains("data-a=\"access\" data-b=\"use-browsers-app\""));
        // Straight to its app only across the Access box, on top of it, so a target still shows its apps
        assertFalse(svg.contains("<path data-a=\"browsers\" data-b=\"use-browsers-app\""));
        assertTrue(svg.contains("class=\"in\" data-a=\"browsers\" data-b=\"use-browsers-app\""));
        assertTrue(svg.lastIndexOf("class=\"in\"") > svg.indexOf("data-k=\"access\""));
    }

    @Test
    public void drawsTheLanesTheCodeDeclares() throws Exception {
        String svg = draw(true);
        assertTrue(svg.contains("data-k=\"auto-quality\""));
        assertTrue(svg.contains("data-k=\"control-switch\""));
        assertTrue(svg.contains("Remote control"));
        // Each box once: the site puts a CI dot on it by its key
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("data-k=\"([^\"]+)\"").matcher(svg);
        java.util.Set<String> keys = new java.util.HashSet<>();
        while (m.find()) assertTrue("twice: " + m.group(1), keys.add(m.group(1)));
        assertTrue(svg.contains("mDNS, presets"));
        // Each paced format climbs into auto quality (two here, RTP doesn't report pace); out of it,
        // one line to each codec and source that declares what it takes, with those words
        assertEquals(2 + 2 + 2, count(svg, "marker-end=\"url(#map-aq)\""));
        assertTrue(svg.contains(">quality, frame rate<"));
        assertTrue(svg.contains(">size<") && svg.contains(">frame rate<"));
        // Two targets into Control, one split to each controller, each into its source
        assertEquals(2 + 2 + 2, count(svg, "marker-end=\"url(#map-ctl)\""));
    }

    @Test
    public void aHiddenModuleIsNowhere() {
        assertEquals(null, Part.of(app("egg", "Egg", false), null));
    }

    @Test
    public void withoutThemNoLanes() throws Exception {
        String svg = draw(false);
        assertFalse(svg.contains("data-k=\"control\""));
        assertFalse(svg.contains(">Access<"));
        assertFalse(svg.contains("class=\"app\""));
    }

    private static Part tuned(Part p, int what) {
        p.tuned = what;
        return p;
    }

    private static int count(String s, String what) {
        int n = 0;
        for (int i = s.indexOf(what); i >= 0; i = s.indexOf(what, i + 1)) n++;
        return n;
    }
}
