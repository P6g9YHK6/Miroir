package com.miroir.core;

import android.view.Surface;

/** Encodes the picture in hardware: the capture draws straight into its input surface. */
public interface VideoCodec extends Module {
    /** Its profiles, the encoder's own choice first. */
    String AUTO = "auto";
    String[] PROFILES = {AUTO, "baseline", "main", "high"};

    /** Its name in the settings: "h264". */
    String name();

    /** The bitrate that gives {@code quality} (in %) at this size and frame rate. */
    int bitrateFor(int width, int height, int fps, int quality);

    /** One of {@link #PROFILES} from what was typed, or null. */
    String parseProfile(String typed);

    /** Whether this phone's encoder makes {@code profile}. */
    boolean offers(String profile);

    /** An encoder, not started yet. */
    Encoder create(int width, int height, int fps, int bitrate, String profile, Sink sink);

    /** Where each encoded frame goes. */
    interface Sink {
        /** The encoder settled on its format: SPS and PPS without start codes. */
        void onFormat(byte[] sps, byte[] pps);

        /** A frame in Annex B, unchanged until two frames later. */
        void onFrame(byte[] frame, int length, long ptsUs, boolean keyframe);

        /** The same frame as a {@link RawRecord}, as soon as it's encoded. */
        void onRaw(byte[] record, boolean keyframe);

        /** Every frame, as soon as it's encoded, whether anyone gets it or not. */
        default void onEncoded(int bytes, boolean keyframe) {}

        /** Nobody would get them: they aren't built. */
        default boolean wantsRaw() { return true; }

        /** Woken from a rest: see {@link Encoder#setSuspended}. */
        default void onResumed() {}
    }

    interface Encoder {
        /** Starts it; returns the surface to draw into. Throws when the phone can't. */
        Surface start() throws Exception;

        Surface surface();

        int width();

        int height();

        int fps();

        byte[] sps();

        byte[] pps();

        /** Such as "avc1.42c032". */
        String codecString();

        /** The profile it makes now, or null before it settled. */
        String profileNow();

        /** The newest keyframe with its SPS and PPS in front, at most {@code maxAgeMs} old. */
        byte[] awaitKeyframe(long maxAgeMs, long timeoutMs) throws InterruptedException;

        /** Whether it settled on its format within {@code timeoutMs}. */
        boolean awaitFormat(long timeoutMs) throws InterruptedException;

        void setBitrate(int bps);

        void requestKeyframe();

        /** Resting while nobody watches: no frames, not even repeats. */
        void setSuspended(boolean on);

        boolean suspended();

        /** When it last gave a frame, in uptime ms. */
        long lastFrameAt();

        void stop();
    }
}
