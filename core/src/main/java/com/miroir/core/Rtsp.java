package com.miroir.core;

import java.net.Socket;
import java.util.Map;

/**
 * RTSP for NVRs and players. It shares the web port: the service hands it the connections that
 * speak RTSP. ONVIF points NVRs at it when it's there.
 */
public interface Rtsp extends Target {
    /** The stream starts with RTSP on. */
    void start(Feed feed);

    /** RTSP goes off, or the stream ends: every client is hung up. */
    void stop();

    /** A connection that speaks RTSP: kept until it ends, on the caller's thread. */
    void serve(Socket socket);

    /** The picture changed shape: clients connect again for the new one. */
    void closeClients();

    /** What RTSP needs from the stream. */
    interface Feed {
        boolean live();

        /** The H.264 encoder's settings once it has them, waited for up to {@code ms}; null without. */
        Hub.Video awaitVideo(long ms) throws InterruptedException;

        /** Frames per second of the H.264 stream. */
        int fps();

        /** "opus", "L16", or null without sound. */
        String audioCodec();

        int audioRate();

        int audioChannels();

        /** Raw records (see RawRecord) of the picture. */
        FanOut videoFeed();

        /** Timed packets of the sound (see AudioCodec.timed). */
        FanOut audioFeed();

        /** Who may watch, or null if anyone may. */
        Login login();

        AuthLimiter limiter();

        /** A client starts watching: its number in the list of viewers. */
        int viewerIn(String address, Map<String, String> headers);

        void viewerOut(int id);

        void viewersChanged();

        /** The phone's sound alone, without a picture: the stream has only the audio track. */
        boolean soundOnly();
    }
}
