package com.miroir.jpeg;

import android.graphics.Bitmap;

import com.miroir.core.ImageCodec;

import java.io.OutputStream;

/** JPEG, in Android's own encoder: each frame of MJPEG, and the snapshots. */
public final class JpegCodec implements ImageCodec {
    @Override public String id() { return "jpeg"; }
    /** Each picture's quality, and how often one is made */
    @Override public int tuned() { return com.miroir.core.Tuned.QUALITY | com.miroir.core.Tuned.FRAME_RATE; }
    @Override public String label() { return "JPEG"; }
    @Override public String name() { return "jpeg"; }

    @Override public boolean encode(Bitmap picture, int quality, OutputStream out) {
        return picture.compress(Bitmap.CompressFormat.JPEG, quality, out);
    }
}
