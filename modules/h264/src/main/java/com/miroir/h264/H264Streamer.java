package com.miroir.h264;

import com.miroir.core.CodecConfig;
import com.miroir.core.ErrorReporter;
import com.miroir.core.SurfaceEncoder;
import com.miroir.core.VideoCodec;

import android.media.MediaCodec;
import android.media.MediaFormat;

/**
 * Hardware H.264 encoding of the virtual display, on the shared {@link SurfaceEncoder}: what's
 * H.264's own is the profile asked for, and SPS and PPS read from csd-0 and csd-1.
 */
final class H264Streamer extends SurfaceEncoder {
    static final int RAW_HEADER = com.miroir.core.RawRecord.HEADER;

    // The H.264 profile asked for (H264Profiles), auto for the phone's own
    private volatile String profile = H264Profiles.AUTO;
    private volatile byte[] spsMade;

    H264Streamer(int width, int height, int fps, int bitrate, VideoCodec.Sink sink) {
        super(MediaFormat.MIMETYPE_VIDEO_AVC, "H264Drain", width, height, fps, bitrate, sink);
    }

    /** Bits per second for a quality setting of 10 to 100: about 0.02 to 0.1 bits per pixel per frame. */
    static int bitrateFor(int width, int height, int fps, int quality) {
        double bpp = 0.02 + (Math.max(10, Math.min(100, quality)) - 10) / 90.0 * 0.08;
        long bps = Math.round((double) width * height * fps * bpp);
        return (int) Math.max(500_000, Math.min(20_000_000, bps));
    }

    /** The encoder's format, with the profile asked for at {@code level}, or the phone's own when 0. */
    private MediaFormat format(String asked, int level) {
        MediaFormat f = format();
        if (level > 0) {
            f.setInteger(MediaFormat.KEY_PROFILE, H264Profiles.codecProfile(asked));
            f.setInteger(MediaFormat.KEY_LEVEL, level);
        }
        return f;
    }

    @Override protected MediaCodec configure() throws Exception {
        String asked = profile;
        int level = H264Profiles.askLevel(H264Profiles.encoderLevels(), asked);
        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        try {
            configure(codec, format(asked, level));
            return codec;
        } catch (RuntimeException e) {
            codec.release();
            if (level == 0) throw e;
            // Listed but refused: the phone's own profile rather than no stream
            ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE,
                "The encoder refused the " + asked + " profile, using its own: " + e.getMessage());
        }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        try {
            configure(codec, format(asked, 0));
        } catch (RuntimeException e) {
            codec.release();
            throw e;
        }
        return codec;
    }

    /** Before start(): the profile to ask for, from H264Profiles. */
    void setProfile(String p) { profile = p != null ? p : H264Profiles.AUTO; }
    /** The profile the encoder makes, from its SPS, or null before it settled or if it's another. */
    @Override public String profileNow() { return H264Profiles.ofSps(spsMade); }

    @Override protected String name() { return "H.264"; }
    @Override protected String noSets() { return "H.264 encoder gave no SPS/PPS"; }
    @Override protected String defaultCodecString() { return "avc1.42e01f"; }

    /** SPS and PPS arrive as csd-0 and csd-1 once the encoder has settled on its format. */
    @Override protected CodecConfig parse(MediaFormat format) {
        byte[] sps = firstNal(format.getByteBuffer("csd-0"));
        java.util.List<byte[]> pps = allNals(format.getByteBuffer("csd-1"));
        if (sps == null || pps.isEmpty() || sps.length < 4) return null;
        return CodecConfig.h264(sps, pps);
    }

    @Override protected void settled(CodecConfig c) {
        byte[] sps = c.get(0);
        spsMade = sps;
        String made = H264Profiles.ofSps(sps), asked = profile;
        if (!H264Profiles.AUTO.equals(asked) && !asked.equals(made))
            ErrorReporter.get().warn(ErrorReporter.Source.IMAGE_ENCODE,
                "Asked for the " + asked + " profile, the encoder makes " + (made != null ? made : "profile " + (sps[1] & 0xff)));
    }

    /**
     * One frame for a viewer that decodes by itself: u32 size of the data, u8 flags (1 for a
     * keyframe), u64 timestamp in microseconds, then the data with start codes. Keyframes get
     * {@code parameterSets} (SPS and PPS) in front unless the encoder already put them there.
     */
    static byte[] rawRecord(byte[] parameterSets, byte[] frame, long ptsUs, boolean key) {
        return com.miroir.core.RawRecord.make(parameterSets, frame, ptsUs, key);
    }

    static byte[] rawRecord(byte[] parameterSets, byte[] frame, int length, long ptsUs, boolean key) {
        return com.miroir.core.RawRecord.make(parameterSets, frame, length, ptsUs, key);
    }

    static byte[] withStartCodes(byte[]... nals) { return com.miroir.core.RawRecord.withStartCodes(nals); }
}
