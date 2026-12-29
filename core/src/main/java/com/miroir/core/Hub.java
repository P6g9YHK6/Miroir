package com.miroir.core;

import android.content.Context;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.util.Map;

/** What the service offers modules. */
public interface Hub {
    Context context();

    /** A module needs the stream in H.264 while it's on; the codec chosen in the app comes back after. */
    void needH264(String who, boolean need);

    /** As {@link #needH264}, for the picture in {@code codec}: what the app can make of it. */
    default void needVideo(String who, String codec, boolean need) {
        if ("h264".equals(codec)) needH264(who, need);
    }

    /** A module sends the stream out by itself while on: the capture and the recording go on as for a viewer. */
    void pushing(String who, boolean on);

    /** A stream runs: the capture is on. */
    default boolean streaming() { return false; }

    /** What RTSP sends, for a push that sends RTP too (WHIP); null without. */
    default Rtsp.Feed rtpFeed() { return null; }

    /** The live MP4 address a device on the network loads without the PIN: a one-time link while {@code who} uses it. */
    String liveUrl(InetAddress phone, String who);

    /** {@code who} is done with the live MP4 link; the last one out ends it. */
    void doneWithLive(String who);

    /** When the service itself last ended the live streams (uptime ms), rebuilding the encoder. */
    long streamsCut();

    /** Only sound is streamed: no picture to hand anyone. */
    boolean soundOnly();

    /** The TVs playing changed: the app redraws them. */
    void tvsChanged();

    /** What the picture encoder settled on: {@link #config} for any codec, sps and pps for H.264. */
    final class Video {
        public final CodecConfig config;
        public final byte[] sps, pps;
        public final int width, height;
        /** Such as "avc1.42c032". */
        public final String codec;

        public Video(byte[] sps, byte[] pps, int width, int height, String codec) {
            this(CodecConfig.h264(sps, pps), width, height, codec);
        }

        public Video(CodecConfig config, int width, int height, String codec) {
            this.config = config;
            this.sps = config.isH264() ? config.get(0) : null;
            this.pps = config.isH264() ? config.get(1) : null;
            this.width = width;
            this.height = height;
            this.codec = codec;
        }
    }

    /**
     * The H.264 encoder for a viewer just in, woken if it rests and waited for a few seconds;
     * null when there's none, after answering the viewer with the error.
     */
    Video awaitVideo(Socket socket) throws InterruptedException;

    /** Asks the encoder for a keyframe. */
    void requestKeyframe();

    /** The recording's format: little-endian samples of {@code bits} (8, 16, or 32 for float). */
    final class Recording {
        public final int rate, channels, bits;

        public Recording(int rate, int channels, int bits) {
            this.rate = rate;
            this.channels = channels;
            this.bits = bits;
        }
    }

    /** The sound being recorded, for a listener just in; null when there's none, after answering it with the error. */
    Recording recording(Socket socket);

    /** What the picture is streamed as now: "jpeg" or "h264"; null when nothing streams. */
    String pictureCodec();

    /**
     * The newest JPEG once it's newer than {@code lastSeq}, or the same again after a while as a
     * keepalive (sooner when the last one sent was {@code fresh}); null when there's none. It comes
     * acquired: release it once written.
     */
    JpegFrames.Frame awaitJpeg(long lastSeq, boolean fresh) throws InterruptedException;

    /** The JPEGs made so far, for a format to tell how many of them its viewers got. */
    int jpegsMade();

    /** One still picture of the stream now, whatever its codec; null when there's none yet. */
    byte[] snapshot() throws InterruptedException;

    /** The viewer page in the language asked for ({@code query}, else a cookie), gzipped or not. */
    byte[] page(String query, Map<String, String> headers, boolean gzip) throws IOException;

    /** What a page gets first on its event stream: each event as {@code data:...} lines. */
    String pageState();

    /** The frames made, bytes sent and bytes of frames so far: a heartbeat tells their pace. */
    long[] counters();

    /** The heartbeat a page gets, on {@code socket} with these request headers. */
    String heartbeat(float fps, long kbps, long bytesPerFrame, Socket socket, Map<String, String> headers);

    /** Paused on the phone: nothing goes out. */
    boolean paused();

    /** The sound in {@code codec} ("opus", "aac") for a new viewer, starting its encoder if needed; null without. */
    SoundTrack sound(String codec);

    /** Whether anyone still wants {@code codec}: an encoder started for viewers stops some time after the last. */
    void soundWanted(String codec, boolean wanted);

    /** Viewers came or went: the capture and the recording follow; a new one may need a keyframe. */
    void viewersChanged(boolean needKeyframe);

    /** A viewer is in, for the list in the app; returns its number for {@link #viewerLeft}. */
    int viewerJoined(Socket socket, Map<String, String> headers, String what);

    void viewerLeft(int viewer);

    /** Answers with an HTTP error and nothing else. */
    void httpError(Socket socket, int code, String text);

    /** Something worth a line in the events. */
    void event(String text);
}
