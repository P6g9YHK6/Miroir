package com.miroir.h264;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;

import java.util.Locale;

/**
 * The H.264 profiles one can ask the encoder for, and which ones this phone's encoder offers.
 * Auto asks for none and takes the phone's own choice, as Miroir always did.
 */
final class H264Profiles {
    private H264Profiles() {}

    static final String AUTO = com.miroir.core.VideoCodec.AUTO, BASELINE = "baseline", MAIN = "main", HIGH = "high";
    static final String[] ALL = {AUTO, BASELINE, MAIN, HIGH};

    // MediaCodecInfo.CodecProfileLevel constants, the constrained ones only named from API 27
    private static final int CONSTRAINED_BASELINE = 0x10000, CONSTRAINED_HIGH = 0x80000;

    /** "auto", "baseline", "main" or "high" for what was typed, or null if it's none of them. */
    static String parse(String typed) {
        if (typed == null) return null;
        String s = typed.trim().toLowerCase(Locale.ROOT);
        for (String p : ALL) if (p.equals(s)) return p;
        return null;
    }

    /** The CodecProfileLevel profile to ask for, or 0 for auto. */
    static int codecProfile(String p) {
        if (BASELINE.equals(p)) return MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline;
        if (MAIN.equals(p)) return MediaCodecInfo.CodecProfileLevel.AVCProfileMain;
        if (HIGH.equals(p)) return MediaCodecInfo.CodecProfileLevel.AVCProfileHigh;
        return 0;
    }

    /** Which of the app's profiles a CodecProfileLevel profile is, the constrained ones with theirs; null for any other. */
    static String of(int codecProfile) {
        switch (codecProfile) {
            case MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline:
            case CONSTRAINED_BASELINE: return BASELINE;
            case MediaCodecInfo.CodecProfileLevel.AVCProfileMain: return MAIN;
            case MediaCodecInfo.CodecProfileLevel.AVCProfileHigh:
            case CONSTRAINED_HIGH: return HIGH;
            default: return null;
        }
    }

    /** The profile a stream's SPS says it is, from its profile_idc; null if not one of the app's. */
    static String ofSps(byte[] sps) {
        if (sps == null || sps.length < 2) return null;
        switch (sps[1] & 0xff) {
            case 66: return BASELINE;
            case 77: return MAIN;
            case 100: return HIGH;
            default: return null;
        }
    }

    /**
     * The highest level the encoder lists for {@code p}, from its profile/level pairs, or 0 when
     * it doesn't list that profile at all. Auto is always there, with no level.
     */
    static int level(int[][] profileLevels, String p) {
        int best = 0;
        for (int[] pl : profileLevels) if (p.equals(of(pl[0]))) best = Math.max(best, pl[1]);
        return best;
    }

    /**
     * The level to ask for with {@code p}: the highest listed, or 4.1 (1080p at 30) from a phone
     * that lists nothing; 0 for auto, which asks for neither.
     */
    static int askLevel(int[][] profileLevels, String p) {
        if (AUTO.equals(p)) return 0;
        return profileLevels.length == 0 ? MediaCodecInfo.CodecProfileLevel.AVCLevel41 : level(profileLevels, p);
    }

    /** Whether {@code p} can be asked for. A phone that lists nothing blocks nothing: start() falls back if refused. */
    static boolean offers(int[][] profileLevels, String p) {
        return AUTO.equals(p) || profileLevels.length == 0 || level(profileLevels, p) > 0;
    }

    private static volatile int[][] cached;

    /** The profile/level pairs of the encoder createEncoderByType picks, read once. Empty if none. */
    static int[][] encoderLevels() {
        int[][] c = cached;
        if (c != null) return c;
        c = new int[0][];
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (!info.isEncoder()) continue;
                boolean avc = false;
                for (String t : info.getSupportedTypes()) avc |= t.equalsIgnoreCase(MediaFormat.MIMETYPE_VIDEO_AVC);
                if (!avc) continue;
                MediaCodecInfo.CodecProfileLevel[] pls = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).profileLevels;
                c = new int[pls.length][];
                for (int i = 0; i < pls.length; i++) c[i] = new int[]{pls[i].profile, pls[i].level};
                break;
            }
        } catch (RuntimeException ignored) {
            // No list on this phone: only Auto is offered
        }
        cached = c;
        return c;
    }

    /** For tests, and the odd phone whose list changes: read it again next time. */
    static void forget() { cached = null; }
}
