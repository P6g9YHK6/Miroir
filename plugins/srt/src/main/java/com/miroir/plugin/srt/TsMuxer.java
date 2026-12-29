package com.miroir.plugin.srt;

import com.miroir.core.Muxer;

import java.util.Arrays;
import java.util.List;

/** MPEG-TS, as SRT carries it: on the map between the codecs and the SRT target. */
final class TsMuxer implements Muxer {
    static final String ID = "mpegts";

    @Override public String id() { return ID; }
    @Override public String label() { return "MPEG-TS"; }
    @Override public String route() { return "srt://\u2026"; }
    @Override public List<String> carries() { return Arrays.asList("h264", "h265", "aac"); }
}
