package com.miroir.diagnostics;

import com.miroir.core.AppFeature;

/** What the app shows to find a problem: the phone's health, the last minute's sparklines, the sound and picture sync test. */
public final class Diagnostics implements AppFeature {
    @Override public String id() { return "diagnostics"; }
    @Override public String label() { return "diagnostics"; }
}
