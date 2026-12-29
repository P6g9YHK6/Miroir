package com.miroir.plugin.hevc;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;

import com.miroir.core.Tuned;
import com.miroir.core.VideoCodec;

/** H.265 in the phone's hardware encoder: about a third less data than H.264 for the same picture. */
public final class HevcCodec implements VideoCodec {
    // Looked up once: the phone's encoders don't change while it runs
    private volatile Boolean available;

    @Override public String id() { return "h265"; }
    @Override public int tuned() { return Tuned.QUALITY | Tuned.FRAME_RATE; }
    @Override public String label() { return "H.265"; }
    @Override public String name() { return "h265"; }

    /** Two thirds of H.264's: about 0.013 to 0.067 bits per pixel per frame. */
    @Override public int bitrateFor(int width, int height, int fps, int quality) {
        return bitrate(width, height, fps, quality);
    }

    static int bitrate(int width, int height, int fps, int quality) {
        double bpp = (0.02 + (Math.max(10, Math.min(100, quality)) - 10) / 90.0 * 0.08) * 2 / 3;
        long bps = Math.round((double) width * height * fps * bpp);
        return (int) Math.max(400_000, Math.min(16_000_000, bps));
    }

    /** The encoder's own profile only (Main on every phone seen) */
    @Override public String parseProfile(String typed) {
        return typed != null && AUTO.equalsIgnoreCase(typed.trim()) ? AUTO : null;
    }

    @Override public boolean offers(String profile) { return AUTO.equals(profile); }

    /** Only where the phone has a hardware H.265 encoder. */
    @Override public boolean available() {
        Boolean a = available;
        if (a == null) available = a = hasEncoder();
        return a;
    }

    static boolean hasEncoder() {
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (!info.isEncoder()) continue;
                for (String type : info.getSupportedTypes()) {
                    if (MediaFormat.MIMETYPE_VIDEO_HEVC.equalsIgnoreCase(type)) return true;
                }
            }
        } catch (RuntimeException ignored) {
            // A phone that can't list its codecs gets H.264 alone
        }
        return false;
    }

    @Override public Encoder create(int width, int height, int fps, int bitrate, String profile, Sink sink) {
        return new HevcEncoder(width, height, fps, bitrate, sink);
    }
}
