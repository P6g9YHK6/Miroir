package com.miroir.opus;

import android.media.MediaFormat;
import android.os.Build;

import androidx.annotation.RequiresApi;

import com.miroir.core.AudioCodec;
import com.miroir.core.FanOut;
import com.miroir.core.Fmp4Muxer;
import com.miroir.core.LiveSound;
import com.miroir.core.SoundEncoder;

/** Encodes captured 16-bit PCM to Opus and hands WebM clusters to a {@link FanOut}. */
@RequiresApi(api = Build.VERSION_CODES.Q)
final class OpusStreamer extends SoundEncoder implements AudioCodec.Encoder {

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
    @Override public Fmp4Muxer.Sound liveSound() {
        LiveSound l = live;
        return l != null ? l.sound : null;
    }

    /** What every new viewer gets first. */
    @Override public byte[] header() { return header; }

    /** Throws if the device has no Opus encoder; the caller then serves PCM only. */
    void start() throws Exception {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE, channels);
        f.setInteger(MediaFormat.KEY_BIT_RATE, channels == 1 ? 64_000 : 96_000);
        start(f);
    }

    @Override protected int samples(byte[] packet, int size) { return OpusCodec.samples(packet[0]); }

    @Override protected void onPacket(byte[] packet, int size, int count, long ptsUs) {
        out.publish(WebmMuxer.cluster(ptsUs / 1000, packet, 0, size), true);
        if (packets != null && packets.size() > 0) packets.publish(AudioCodec.timed(ptsUs, packet, 0, size), true);
        LiveSound l = live;
        if (l != null) l.add(java.util.Arrays.copyOf(packet, size), count, ptsUs);
    }

}
