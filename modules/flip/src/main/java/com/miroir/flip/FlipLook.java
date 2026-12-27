package com.miroir.flip;

import com.miroir.core.Look;

/** The whole picture mirrored left to right or upside down, for a camera mounted the other way. */
public final class FlipLook implements Look {
    public static final String NONE = "none", H = "horizontal", V = "vertical";
    private volatile String flip = NONE;

    @Override public String id() { return "flip"; }
    @Override public String label() { return "Flip"; }
    @Override public String key() { return "flip"; }
    @Override public void set(String value) { flip = H.equals(value) || V.equals(value) ? value : NONE; }
    @Override public boolean on() { return !NONE.equals(flip); }
    @Override public boolean flipX() { return H.equals(flip); }
    @Override public boolean flipY() { return V.equals(flip); }
}
