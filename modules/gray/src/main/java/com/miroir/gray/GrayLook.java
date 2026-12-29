package com.miroir.gray;

import android.content.Context;

import com.miroir.core.VideoMod;
import com.miroir.core.VideoStep;

/** Everything before it in the chain, in gray: for a camera that doesn't need colors or a calmer screen. */
public final class GrayLook implements VideoMod {
    @Override public String id() { return "gray"; }
    @Override public String label() { return "Grayscale"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "gray_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "gray_hint"); }

    @Override
    public VideoStep step() {
        return new VideoStep() {
            @Override public String value() { return ""; }
            @Override public void set(String value) {}
            @Override public String summary(Context c) { return ""; }
            @Override public boolean gray() { return true; }
        };
    }
}
