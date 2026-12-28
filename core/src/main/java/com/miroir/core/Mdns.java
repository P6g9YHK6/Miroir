package com.miroir.core;

import android.content.Context;

/** miroir.local, and the stream announced to the network's browsers and NVRs. */
public interface Mdns extends AppFeature {
    /** Answers as {@code name}.local, or the first free name after it, for the server on {@code port}. */
    void start(Context c, String name, int port, boolean https);

    void stop();

    /** The name claimed, or null before one is. */
    String claimedHost();
}
