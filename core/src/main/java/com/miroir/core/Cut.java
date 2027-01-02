package com.miroir.core;

import java.util.List;
import java.util.Locale;

/**
 * What is cut off each edge of the screen before it is streamed, in percent of the screen as it is
 * turned now: what the video chain's steps {@link VideoStep#crop() cut}, one after another. The part
 * left is sized like the whole screen would be, so a cut also means fewer pixels to encode and send.
 * Immutable.
 */
public final class Cut {

    public static final Cut NONE = new Cut(0, 0, 0, 0);

    public final float left, top, right, bottom;

    private Cut(float left, float top, float right, float bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    /** Percents cut off each edge, as they are. */
    public static Cut of(float left, float top, float right, float bottom) {
        Cut c = new Cut(left, top, right, bottom);
        return c.none() ? NONE : c;
    }

    /**
     * The part of the screen the chain keeps: each step that's on cuts what's left before it,
     * as the flips and turns before it showed it. In the screen's own way round, as the remote control maps it.
     */
    public static Cut chain(List<VideoStep> on) {
        Cut c = NONE;
        int look = 0;
        for (VideoStep s : on) {
            float[] e = s.crop();
            if (e != null) c = c.then(e, look);
            look = Look.combine(look, Look.of(s));
        }
        return c;
    }

    /**
     * This, then {@code e} (shares of what's left: left, top, right, bottom) cut off it as the
     * look {@code look} ({@link Look}'s bits) shows it.
     */
    public Cut then(float[] e, int look) {
        boolean swap = (look & Look.SWAP) != 0, fx = (look & Look.FLIP_X) != 0, fy = (look & Look.FLIP_Y) != 0;
        // The screen's edge (0 left, 1 top, 2 right, 3 bottom) the picture's left and top are on
        int l = swap ? (fx ? 3 : 1) : (fx ? 2 : 0), t = swap ? (fy ? 2 : 0) : (fy ? 3 : 1);
        float[] s = new float[4];
        s[l] = e[0];
        s[(l + 2) % 4] = e[2];
        s[t] = e[1];
        s[(t + 2) % 4] = e[3];
        float w = 100 - left - right, h = 100 - top - bottom;
        Cut c = new Cut(left + s[0] * w, top + s[1] * h, right + s[2] * w, bottom + s[3] * h);
        return c.none() ? NONE : c;
    }

    public boolean none() { return left == 0 && top == 0 && right == 0 && bottom == 0; }

    /** What is left of a {@code w} wide screen, at least 1. */
    public int width(int w)  { return Math.max(1, Math.round(w * (100 - left - right) / 100f)); }
    public int height(int h) { return Math.max(1, Math.round(h * (100 - top - bottom) / 100f)); }

    /**
     * Where the part left goes in a {@code outW} by {@code outH} stream when the whole screen is
     * {@code screenW} by {@code screenH}: as big as fits, centered. Left, top, width, height in pixels.
     */
    public float[] place(int outW, int outH, int screenW, int screenH) {
        float cw = screenW * (100 - left - right) / 100f, ch = screenH * (100 - top - bottom) / 100f;
        float s = Math.min(outW / cw, outH / ch);
        float w = cw * s, h = ch * s;
        return new float[]{(outW - w) / 2, (outH - h) / 2, w, h};
    }

    /**
     * How a spot on such a stream maps to the screen, for the remote control: x start and size,
     * the part's left and right, then the same for y. A touch on the bars around the part is held
     * at the part's edge.
     */
    public float[] picture(int outW, int outH, int screenW, int screenH) {
        if (none() || outW <= 0 || outH <= 0 || screenW <= 0 || screenH <= 0) return new float[]{0, 1, 0, 1, 0, 1, 0, 1};
        float[] r = place(outW, outH, screenW, screenH);
        float keptW = (100 - left - right) / 100f, keptH = (100 - top - bottom) / 100f;
        float l = left / 100f, t = top / 100f;
        return new float[]{
            l - r[0] / r[2] * keptW, outW / r[2] * keptW, l, l + keptW,
            t - r[1] / r[3] * keptH, outH / r[3] * keptH, t, t + keptH};
    }

    /** For the logs: "off", or the four percents. */
    @Override public String toString() {
        return none() ? "off" : percent(left) + "," + percent(top) + "," + percent(right) + "," + percent(bottom);
    }

    private static String percent(float v) {
        return v == Math.round(v) ? String.valueOf(Math.round(v)) : String.format(Locale.ROOT, "%.2f", v);
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Cut)) return false;
        Cut c = (Cut) o;
        return Float.compare(c.left, left) == 0 && Float.compare(c.top, top) == 0 && Float.compare(c.right, right) == 0 && Float.compare(c.bottom, bottom) == 0;
    }

    @Override public int hashCode() { return java.util.Arrays.hashCode(new float[]{left, top, right, bottom}); }
}
