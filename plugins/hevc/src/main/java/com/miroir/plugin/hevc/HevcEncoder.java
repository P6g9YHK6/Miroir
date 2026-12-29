package com.miroir.plugin.hevc;

import android.media.MediaFormat;

import com.miroir.core.CodecConfig;
import com.miroir.core.Hevc;
import com.miroir.core.SurfaceEncoder;
import com.miroir.core.VideoCodec;

import java.nio.ByteBuffer;

/** Hardware H.265 encoding of the virtual display, on the app's shared {@link SurfaceEncoder}. */
final class HevcEncoder extends SurfaceEncoder {
    HevcEncoder(int width, int height, int fps, int bitrate, VideoCodec.Sink sink) {
        super(MediaFormat.MIMETYPE_VIDEO_HEVC, "HevcDrain", width, height, fps, bitrate, sink);
    }

    @Override protected String name() { return "H.265"; }
    @Override protected String noSets() { return "H.265 encoder gave no VPS/SPS/PPS"; }
    @Override protected String defaultCodecString() { return "hvc1.1.6.L93.B0"; }

    /** VPS, SPS and PPS arrive together as csd-0 once the encoder has settled on its format. */
    @Override protected CodecConfig parse(MediaFormat format) {
        ByteBuffer b = format.getByteBuffer("csd-0");
        if (b == null) return null;
        byte[] raw = new byte[b.remaining()];
        b.duplicate().get(raw);
        return Hevc.fromAnnexB(raw, 0, raw.length);
    }
}
