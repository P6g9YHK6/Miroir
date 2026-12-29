package com.miroir.h264;

import com.miroir.core.VideoCodec;

/** H.264 in the phone's hardware encoder, for MP4, raw H.264, RTSP and the TVs. */
public final class H264Codec implements VideoCodec {
    @Override public String id() { return "h264"; }
    /** Its bitrate, from the quality, and its frames a second */
    @Override public int tuned() { return com.miroir.core.Tuned.QUALITY | com.miroir.core.Tuned.FRAME_RATE; }
    @Override public String label() { return "H.264"; }
    @Override public String name() { return "h264"; }

    @Override public int bitrateFor(int width, int height, int fps, int quality) {
        return H264Streamer.bitrateFor(width, height, fps, quality);
    }

    @Override public String parseProfile(String typed) { return H264Profiles.parse(typed); }

    @Override public boolean offers(String profile) { return H264Profiles.offers(H264Profiles.encoderLevels(), profile); }

    @Override public Encoder create(int width, int height, int fps, int bitrate, String profile, Sink sink) {
        H264Streamer s = new H264Streamer(width, height, fps, bitrate, sink);
        s.setProfile(profile);
        return s;
    }
}
