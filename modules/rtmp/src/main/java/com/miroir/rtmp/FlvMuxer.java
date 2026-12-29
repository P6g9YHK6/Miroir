package com.miroir.rtmp;

import com.miroir.core.Muxer;

import java.util.Arrays;
import java.util.List;

/** FLV, as RTMP carries it: on the map between the codecs and the RTMP target. */
public final class FlvMuxer implements Muxer {
    @Override public String id() { return "flv"; }
    @Override public String label() { return "FLV"; }
    @Override public String route() { return "rtmp://\u2026"; }
    @Override public List<String> carries() { return Arrays.asList("h264", "aac"); }
}
