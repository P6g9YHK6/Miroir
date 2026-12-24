package com.miroir;

import android.media.MediaFormat;
import android.os.Build;

import androidx.annotation.RequiresApi;

/** Encodes captured 16-bit PCM to Opus and hands WebM clusters to a {@link FanOut}. */
@RequiresApi(api = Build.VERSION_CODES.Q)
final class OpusStreamer extends SoundEncoder {

    static final int SAMPLE_RATE = 48000;

    private final FanOut out;
    // Bare packets for RTSP, each with its timestamp in front: see {@link #timed}
    private final FanOut packets;
    private final byte[] header;
    /** Each packet as it comes out, for {@code /live.mp4}: see {@link LiveSound}. */
    private volatile LiveSound live;

    OpusStreamer(int channels, FanOut out) { this(channels, out, null); }

    OpusStreamer(int channels, FanOut out, FanOut packets) {
        super("Opus", SAMPLE_RATE, channels);
        this.out = out;
        this.packets = packets;
        this.header = WebmMuxer.header(channels, SAMPLE_RATE);
    }

    void setLive(LiveSound live) { this.live = live; }

    /** The sound track for {@code /live.mp4}, or null without one. */
    Fmp4Muxer.Sound liveSound() {
        LiveSound l = live;
        return l != null ? l.sound : null;
    }

    /** What every new viewer gets first. */
    byte[] header() { return header; }

    /** Throws if the device has no Opus encoder; the caller then serves PCM only. */
    void start() throws Exception {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE, channels);
        f.setInteger(MediaFormat.KEY_BIT_RATE, channels == 1 ? 64_000 : 96_000);
        start(f);
    }

    @Override int samples(byte[] packet, int size) { return samples(packet[0]); }

    @Override void onPacket(byte[] packet, int size, int count, long ptsUs) {
        out.publish(WebmMuxer.cluster(ptsUs / 1000, packet, 0, size), true);
        if (packets != null && packets.size() > 0) packets.publish(timed(ptsUs, packet, 0, size), true);
        LiveSound l = live;
        if (l != null) l.add(java.util.Arrays.copyOf(packet, size), count, ptsUs);
    }

    /** Samples in an Opus packet at 48 kHz, from its first byte (RFC 6716, section 3.1). */
    static int samples(byte toc) {
        int config = (toc & 0xff) >> 3;
        int frame;
        if (config < 12) frame = new int[]{480, 960, 1920, 2880}[config & 3];      // SILK
        else if (config < 16) frame = (config & 1) == 0 ? 480 : 960;               // hybrid
        else frame = new int[]{120, 240, 480, 960}[config & 3];                    // CELT
        // Packets of code 1 and 2 hold two frames; code 3 says how many in its next byte, rare here
        int code = toc & 3;
        return code == 0 ? frame : frame * 2;
    }

    /** A timestamp in microseconds (8 bytes, big-endian), then the data. */
    static byte[] timed(long ptsUs, byte[] data, int offset, int length) {
        return java.nio.ByteBuffer.allocate(8 + length).putLong(ptsUs).put(data, offset, length).array();
    }
}
