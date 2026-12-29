package com.miroir;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Turns one H.264 or H.265 keyframe into a JPEG, for /snapshot.jpg while the stream is encoded,
 * where the phone never has the picture as pixels. A decoder is made for each picture: snapshots
 * are rare and cached, and a decoder kept open would hold memory for nothing.
 */
final class SnapshotDecoder {

    private static final long WAIT_US = 10_000;
    private static final long GIVE_UP_MS = 2000;

    private SnapshotDecoder() {}

    /** {@code keyframe} is Annex B with its SPS and PPS first. Null if the phone couldn't decode it. */
    static byte[] toJpeg(byte[] sps, byte[] pps, byte[] keyframe, int width, int height, int quality)
            throws IOException {
        return toJpeg(com.miroir.core.CodecConfig.h264(sps, pps), keyframe, width, height, quality);
    }

    /** The same for either codec: H.265's VPS, SPS and PPS go together as csd-0. */
    static byte[] toJpeg(com.miroir.core.CodecConfig config, byte[] keyframe, int width, int height, int quality)
            throws IOException {
        boolean hevc = config.isH265();
        String mime = hevc ? MediaFormat.MIMETYPE_VIDEO_HEVC : MediaFormat.MIMETYPE_VIDEO_AVC;
        MediaCodec codec = MediaCodec.createDecoderByType(mime);
        try {
            MediaFormat f = MediaFormat.createVideoFormat(mime, width, height);
            if (hevc) {
                f.setByteBuffer("csd-0", ByteBuffer.wrap(config.annexB()));
            } else {
                f.setByteBuffer("csd-0", ByteBuffer.wrap(com.miroir.core.RawRecord.withStartCodes(config.get(0))));
                f.setByteBuffer("csd-1", ByteBuffer.wrap(com.miroir.core.RawRecord.withStartCodes(config.get(1))));
            }
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            codec.configure(f, null, null, 0);
            codec.start();

            boolean queued = false, ended = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long deadline = android.os.SystemClock.uptimeMillis() + GIVE_UP_MS;
            while (android.os.SystemClock.uptimeMillis() < deadline) {
                if (!ended) {
                    int in = codec.dequeueInputBuffer(WAIT_US);
                    if (in >= 0) {
                        ByteBuffer buf = codec.getInputBuffer(in);
                        if (!queued && buf != null && buf.capacity() >= keyframe.length) {
                            buf.clear();
                            buf.put(keyframe);
                            codec.queueInputBuffer(in, 0, keyframe.length, 0, 0);
                            queued = true;
                        } else {
                            // Then the end, so the decoder hands the picture over instead of waiting for more
                            codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            ended = true;
                            if (!queued) return null;
                        }
                    }
                }
                int out = codec.dequeueOutputBuffer(info, WAIT_US);
                if (out < 0) continue;
                try {
                    if (info.size > 0) {
                        Image image = codec.getOutputImage(out);
                        if (image != null) {
                            try {
                                return jpeg(image, quality);
                            } finally {
                                image.close();
                            }
                        }
                    }
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return null;
                } finally {
                    codec.releaseOutputBuffer(out, false);
                }
            }
            return null;
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new IOException("H.264 decoder: " + e.getMessage(), e);
        } finally {
            try { codec.stop(); } catch (Exception ignored) {}
            codec.release();
        }
    }

    private static byte[] jpeg(Image image, int quality) {
        Rect crop = image.getCropRect();
        int w = crop.width() & ~1, h = crop.height() & ~1;
        Image.Plane[] p = image.getPlanes();
        byte[] nv21 = new byte[w * h * 3 / 2];
        toNv21(p[0].getBuffer(), p[0].getRowStride(), p[0].getPixelStride(),
            p[1].getBuffer(), p[2].getBuffer(), p[1].getRowStride(), p[1].getPixelStride(),
            crop.left & ~1, crop.top & ~1, w, h, nv21);
        ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
        new YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(new Rect(0, 0, w, h), quality, out);
        return out.toByteArray();
    }

    /**
     * Copies a YUV 4:2:0 picture in any plane layout into NV21 (all of Y, then V and U by turns),
     * the one layout {@link YuvImage} takes. {@code left} and {@code top} must be even.
     */
    static void toNv21(ByteBuffer y, int yRow, int yPixel, ByteBuffer u, ByteBuffer v, int uvRow, int uvPixel,
                       int left, int top, int w, int h, byte[] out) {
        int o = 0;
        for (int row = 0; row < h; row++) {
            int base = (top + row) * yRow + left * yPixel;
            for (int col = 0; col < w; col++) out[o++] = y.get(base + col * yPixel);
        }
        for (int row = 0; row < h / 2; row++) {
            int base = (top / 2 + row) * uvRow + (left / 2) * uvPixel;
            for (int col = 0; col < w / 2; col++) {
                int i = base + col * uvPixel;
                out[o++] = v.get(i);
                out[o++] = u.get(i);
            }
        }
    }
}
