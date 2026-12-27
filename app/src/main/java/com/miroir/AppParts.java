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
        if (!light) p.add(Part.source("camera", "Camera", Part.PICTURE));
        if (!light) p.add(Part.mod("bubble", "Camera bubble"));
        if (!light) p.add(Part.mod("gray", "Grayscale"));
        if (!light) p.add(Part.mod("flip", "Flip"));

        p.add(Part.codec("h264", "H.264", Part.PICTURE));
        p.add(Part.codec("jpeg", "JPEG", Part.PICTURE));
        p.add(Part.codec("aac", "AAC", Part.SOUND));
        p.add(Part.codec("pcm", "PCM", Part.SOUND));

        p.add(Part.format("annexb", "Raw H.264", "/video.h264", "h264"));
        p.add(Part.format("webm", "WebM", "/audio.webm", "opus"));
        p.add(Part.format("wav", "WAV", "/audio", "pcm"));
        p.add(Part.format("mjpeg", "MJPEG", "/stream", "jpeg", "/snapshot.jpg", "jpeg"));
        p.add(Part.format("rtp", "RTP", "rtsp://…/live", "h264,opus,pcm"));

        // Measured in real browsers by scripts/live-mp4-test.mjs
        p.add(Part.target("browsers", c.getString(R.string.targets_browsers), Use.list(
                new Use("Chrome, Edge, Firefox", light ? "" : "Opus or AAC in MP4", true),
                new Use("Safari", light ? "" : "AAC only in MP4", true)),
            "mp4", "h264,opus,aac", "annexb", "h264", "webm", "opus", "wav", "pcm", "mjpeg", "jpeg"));
        // MiroirService.LINKS: the addresses apps open themselves
        p.add(Part.target("links", c.getString(R.string.direct_links_label), Use.list(
                new Use("OctoPrint, Mainsail, Fluidd", "MJPEG", false),
                new Use("VLC", "", false),
                new Use("Home Assistant", "MJPEG or MP4", false)),
            "mjpeg", "jpeg", "mp4", "h264,opus,aac", "wav", "pcm"));
        if (!light) {
            p.add(Part.target("rtsp", c.getString(R.string.rtsp_label), Use.list(
                    new Use("VLC", "", false),
                    new Use("Frigate, go2rtc, Scrypted", "", false)),
                "rtp", "h264,opus,pcm"));
            // RTSP when it's on, otherwise the HTTP stream (Onvif.streamUri)
            p.add(Part.target("onvif", c.getString(R.string.onvif_label), Use.list(
                    new Use("Blue Iris, Agent DVR", "", false),
                    new Use("Home Assistant", "MJPEG or MP4", false)),
                "rtp", "h264,opus,pcm", "mp4", "h264", "mjpeg", "jpeg"));
        }
        return p;
    }

}
