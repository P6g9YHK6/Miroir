package com.miroir.core;

import android.content.Context;

import java.net.InetAddress;

/** What the service offers modules. */
public interface Hub {
    Context context();

    /** A module needs the stream in H.264 while it's on; the codec chosen in the app comes back after. */
    void needH264(String who, boolean need);

    /** The live MP4 address a device on the network loads without the PIN: a one-time link while {@code who} uses it. */
    String liveUrl(InetAddress phone, String who);

    /** {@code who} is done with the live MP4 link; the last one out ends it. */
    void doneWithLive(String who);

    /** When the service itself last ended the live streams (uptime ms), rebuilding the encoder. */
    long streamsCut();

    /** Only sound is streamed: no picture to hand anyone. */
    boolean soundOnly();

    /** The TVs playing changed: the app redraws them. */
    void tvsChanged();
}
