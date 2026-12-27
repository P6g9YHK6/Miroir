package com.miroir.aac;

import com.miroir.core.AudioCodec;
import com.miroir.core.SoundEncoder;
import com.miroir.core.SoundListener;
import com.miroir.core.SoundTrack;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;

/**
 * AAC-LC for {@code /live.mp4} viewers whose browser can't play Opus in MP4 (Safari). Runs only
 * while such a viewer watches.
 */
final class AacStreamer extends SoundEncoder implements AudioCodec.Encoder {

    /** Samples per AAC-LC frame. */
    static final int FRAME = 1024;

    private final SoundListener live;
    private final SoundTrack track;

    AacStreamer(int rate, int channels, SoundListener live) {
        super("AAC", rate, channels);
        this.live = live;
        this.track = new SoundTrack("aac", rate, channels, config(rate, channels));
    }

    @Override public SoundTrack track() { return track; }

    /** Its packets go into MP4 only, which needs no header of its own. */
    @Override public byte[] header() { return new byte[0]; }

    /** Throws if the device has no AAC encoder. */
    void start() throws Exception {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels);
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        f.setInteger(MediaFormat.KEY_BIT_RATE, channels == 1 ? 64_000 : 128_000);
        start(f);
    }

    @Override protected int samples(byte[] packet, int size) { return FRAME; }

    @Override protected void onPacket(byte[] packet, int size, int count, long ptsUs) {
        live.soundPacket(track, java.util.Arrays.copyOf(packet, size), count, ptsUs);
    }

    /**
     * The AudioSpecificConfig of AAC-LC (ISO/IEC 14496-3): object type 2, the rate's index and
     * the channel count, the same as the encoder's csd-0.
     */
    static byte[] config(int rate, int channels) {
        int[] rates = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350};
        int index = 4;
        for (int i = 0; i < rates.length; i++) if (rates[i] == rate) index = i;
        int bits = (2 << 11) | (index << 7) | (channels << 3);
        return new byte[]{(byte) (bits >> 8), (byte) bits};
    }
}
