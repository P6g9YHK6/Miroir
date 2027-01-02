package com.miroir.core;

import android.content.Context;

import java.net.Socket;

/** The phone's health (battery, heat, Wi-Fi), for a viewer page that shares diagnostics. */
public interface Health extends Module {
    /** One JSON object; {@code socket} is the viewer's connection. */
    String json(Context c, Socket socket);

    /** Opens the smoothness test, named {@code label} for screen readers; null when there is none. */
    default android.content.Intent smoothTest(Context c, String label) { return null; }
}
