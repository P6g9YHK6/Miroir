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


    @Override public String id() { return "links"; }
    /** Its settings under the names they always had; a push's also as push_ and its id. */
    @Override public java.util.List<com.miroir.core.Setting> settings() { return java.util.Arrays.asList(com.miroir.core.Setting.toggle("direct_links", null, false).hint("direct_links_hint").view("switch_direct_links"), com.miroir.core.Setting.status("links").view("tv_direct_links").mono(), com.miroir.core.Setting.who().view("slot_who_direct")); }
    @Override public String label() { return "Direct links"; }
    @Override public String title(android.content.Context c) { return com.miroir.core.Words.get(c, "direct_links_label"); }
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
