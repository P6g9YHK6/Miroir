package com.miroir;

import android.content.Context;

import com.miroir.core.Part;
import com.miroir.core.Part.Use;

import java.util.ArrayList;
import java.util.List;

/**
 * What's still inside the app, declared for the map of the build (ModuleMap) as modules declare
 * themselves. A part leaves this list when it becomes a module.
 */
final class AppParts {
    private AppParts() {}

    static List<Part> all(Context c, boolean light) {
        List<Part> p = new ArrayList<>();
        p.add(Part.source("screen", "Screen", Part.PICTURE));
        // The camera's place in the picture: the compositor's, with the camera module
        if (com.miroir.core.Modules.find("camera") != null) p.add(Part.mod("bubble", "Camera bubble"));

        p.add(Part.codec("pcm", "PCM", Part.SOUND));

        p.add(Part.format("rtp", "RTP", "rtsp://…/live", "h264,opus,pcm"));

        // MiroirService.LINKS: the addresses apps open themselves
        p.add(Part.target("links", c.getString(R.string.direct_links_label), Use.list(
                new Use("OctoPrint, Mainsail, Fluidd", "MJPEG", false),
                new Use("VLC", "", false),
                new Use("Home Assistant", "MJPEG or MP4", false)),
            "mjpeg", "jpeg", "mp4", "h264,opus,aac", "wav", "pcm"));
        return p;
    }

}
