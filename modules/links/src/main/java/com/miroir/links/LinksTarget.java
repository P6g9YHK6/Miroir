package com.miroir.links;

import com.miroir.core.DirectLinks;
import com.miroir.core.Part;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The stream's own addresses, for apps that open them without the viewer page. */
public final class LinksTarget implements DirectLinks {
    private static final Set<String> LINKS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "/stream", "/snapshot.jpg", "/video.mp4", "/live.mp4", "/audio",
        // HLS: the playlist, then what it lists
        "/live.m3u8", "/live-init.mp4", "/live.m4s")));
    private final int title;

    /** {@code title}: its name in the app's settings, a string resource of the app's. */
    public LinksTarget(int title) { this.title = title; }

    @Override public String id() { return "links"; }
    @Override public String label() { return "Direct links"; }
    @Override public int title() { return title; }
    @Override public Set<String> links() { return LINKS; }

    @Override public Map<String, List<String>> plays() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("mjpeg", Collections.singletonList("jpeg"));
        m.put("mp4", Arrays.asList("h264", "opus", "aac"));
        m.put("wav", Collections.singletonList("pcm"));
        m.put("hls", Arrays.asList("h264", "aac"));
        return m;
    }

    /** Whichever of those the build has. */
    @Override public List<String> needs() { return Collections.emptyList(); }

    @Override public List<Part.Use> worksWith() {
        return Part.Use.list(
            new Part.Use("OctoPrint", "MJPEG", true),
            new Part.Use("Mainsail, Fluidd", "MJPEG", false),
            new Part.Use("VLC", "", true),
            new Part.Use("Home Assistant", "MJPEG or MP4", true));
    }
}
