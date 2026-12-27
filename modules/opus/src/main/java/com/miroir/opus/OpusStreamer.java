package com.miroir.opus;

import android.media.MediaFormat;
import android.os.Build;

import androidx.annotation.RequiresApi;

import com.miroir.core.AudioCodec;
import com.miroir.core.FanOut;
import com.miroir.core.SoundEncoder;
import com.miroir.core.SoundListener;
import com.miroir.core.SoundTrack;

/** Encodes captured 16-bit PCM to Opus and hands WebM clusters to a {@link FanOut}. */
@RequiresApi(api = Build.VERSION_CODES.Q)
final class OpusStreamer extends SoundEncoder implements AudioCodec.Encoder {

    static final int SAMPLE_RATE = 48000;

    // Bare packets for RTSP, each with its timestamp in front: see AudioCodec.timed
    private final FanOut packets;
    /** Each packet as it comes out, for the formats. */
    private volatile SoundListener live;
    private final SoundTrack track;

    OpusStreamer(int channels, FanOut packets) {
        super("Opus", SAMPLE_RATE, channels);
        this.packets = packets;
        this.track = new SoundTrack("opus", SAMPLE_RATE, channels, null);
    }

    void setLive(SoundListener live) { this.live = live; }

    @Override public SoundTrack track() { return track; }

    /** Throws if the device has no Opus encoder; the caller then serves PCM only. */
    void start() throws Exception {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE, channels);
        f.setInteger(MediaFormat.KEY_BIT_RATE, channels == 1 ? 64_000 : 96_000);
        start(f);
    }

    @Override protected int samples(byte[] packet, int size) { return OpusCodec.samples(packet[0]); }

    @Override protected void onPacket(byte[] packet, int size, int count, long ptsUs) {
        if (packets != null && packets.size() > 0) packets.publish(AudioCodec.timed(ptsUs, packet, 0, size), true);
        SoundListener l = live;
        if (l != null) l.soundPacket(track, java.util.Arrays.copyOf(packet, size), count, ptsUs);
    }
}
