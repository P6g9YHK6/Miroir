package com.miroir.flip;

import android.content.Context;

import com.miroir.core.VideoMod;
import com.miroir.core.VideoStep;

import java.util.Arrays;
import java.util.List;

/** Everything before it in the chain, mirrored or upside down: for a camera mounted the other way. */
public final class FlipLook implements VideoMod {
    public static final String H = "horizontal", V = "vertical";

    @Override public String id() { return "flip"; }
    @Override public String label() { return "Flip"; }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "flip_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "flip_hint"); }
    @Override public VideoStep step() { return new Flip(); }

    /** "horizontal" (mirrored, the default) or "vertical" (upside down). */
    static final class Flip implements VideoStep {
        private volatile boolean upsideDown;

        @Override public String value() { return upsideDown ? V : H; }
        @Override public void set(String value) { upsideDown = V.equals(value); }
        @Override public String summary(Context c) { return picks(c).get(picked()); }

        @Override
        public List<String> picks(Context c) {
            return Arrays.asList(com.miroir.core.Words.get(c, "flip_h"), com.miroir.core.Words.get(c, "flip_v"));
        }

        @Override public int picked() { return upsideDown ? 1 : 0; }
        @Override public void pick(int i) { upsideDown = i == 1; }
        @Override public boolean flipX() { return !upsideDown; }
        @Override public boolean flipY() { return upsideDown; }
    }
}
