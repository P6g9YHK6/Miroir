package com.miroir.gray;

import com.miroir.core.Look;

/** The whole picture in gray, for a camera that doesn't need colors or a calmer screen. */
public final class GrayLook implements Look {
    private volatile boolean on;

    @Override public String id() { return "gray"; }
    @Override public String label() { return "Grayscale"; }
    @Override public String key() { return "grayscale"; }
    @Override public void set(String value) { on = "true".equals(value); }
    @Override public boolean on() { return on; }
    @Override public boolean gray() { return on; }
}
