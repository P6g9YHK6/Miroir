package com.miroir.diagnostics;

import android.content.Context;

import com.miroir.core.AppFeature;
import com.miroir.core.Health;

import java.net.Socket;

/** What the app shows to find a problem: the phone's health, the last minute's sparklines, the sound and picture sync test. */
public final class Diagnostics implements AppFeature, Health {
    @Override public String id() { return "diagnostics"; }
    @Override public String label() { return "diagnostics"; }
    @Override public String json(Context c, Socket socket) { return PhoneHealth.json(c, socket); }
}
