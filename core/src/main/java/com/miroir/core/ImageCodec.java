package com.miroir.core;

import android.graphics.Bitmap;

import java.io.OutputStream;

/** Encodes one picture at a time, for MJPEG and snapshots. */
public interface ImageCodec extends Module {
    /** Its name in the settings: "jpeg". */
    String name();

    /** Writes {@code picture} at {@code quality} (in %); false when it couldn't. */
    boolean encode(Bitmap picture, int quality, OutputStream out);
}
