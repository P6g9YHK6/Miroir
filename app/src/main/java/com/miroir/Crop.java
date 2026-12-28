package com.miroir;

import java.util.Locale;

/**
 * What is cut off each edge of the screen before it is streamed, in percent of the screen as it is
 * turned now. The part left is sized like the whole screen would be, so a crop also means fewer
 * pixels to encode and send. Immutable.
 */
final class Crop {

    /** Most that one edge may take, and least that may be left on each axis. */
    static final int MAX_EDGE = 90, MIN_LEFT = 10;

    static final Crop NONE = new Crop(0, 0, 0, 0);

    final int left, top, right, bottom;

    private Crop(int left, int top, int right, int bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    /** Null if an edge is out of 0 to {@link #MAX_EDGE}, or less than {@link #MIN_LEFT}% would be left. */
    static Crop of(int left, int top, int right, int bottom) {
        if (!edge(left) || !edge(top) || !edge(right) || !edge(bottom)) return null;
        if (100 - left - right < MIN_LEFT || 100 - top - bottom < MIN_LEFT) return null;
        if (left == 0 && top == 0 && right == 0 && bottom == 0) return NONE;
        return new Crop(left, top, right, bottom);
    }

    private static boolean edge(int v) { return v >= 0 && v <= MAX_EDGE; }

    /** {@code off}, {@code 0}, or four percents {@code left,top,right,bottom}; null if it isn't one. */
    static Crop parse(String s) {
        if (s == null) return null;
        s = s.trim().toLowerCase(Locale.ROOT);
        if (s.equals("off") || s.equals("none") || s.equals("0")) return NONE;
        String[] p = s.split(",");
        if (p.length != 4) return null;
        try {
            return of(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()),
                Integer.parseInt(p[2].trim()), Integer.parseInt(p[3].trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    boolean none() { return left == 0 && top == 0 && right == 0 && bottom == 0; }

    /** What is left of a {@code w} wide screen, at least 1. */
    int width(int w)  { return Math.max(1, Math.round(w * (100 - left - right) / 100f)); }
    int height(int h) { return Math.max(1, Math.round(h * (100 - top - bottom) / 100f)); }

    /**
     * Where the part left goes in a {@code outW} by {@code outH} stream when the whole screen is
     * {@code screenW} by {@code screenH}: as big as fits, centered. Left, top, width, height in pixels.
     */
    float[] place(int outW, int outH, int screenW, int screenH) {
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
    float[] picture(int outW, int outH, int screenW, int screenH) {
        if (none() || outW <= 0 || outH <= 0 || screenW <= 0 || screenH <= 0) return new float[]{0, 1, 0, 1, 0, 1, 0, 1};
        float[] r = place(outW, outH, screenW, screenH);
        float keptW = (100 - left - right) / 100f, keptH = (100 - top - bottom) / 100f;
        float l = left / 100f, t = top / 100f;
        return new float[]{
            l - r[0] / r[2] * keptW, outW / r[2] * keptW, l, l + keptW,
            t - r[1] / r[3] * keptH, outH / r[3] * keptH, t, t + keptH};
    }

    /** As {@link #parse} takes it. */
    @Override public String toString() {
        return none() ? "off" : left + "," + top + "," + right + "," + bottom;
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Crop)) return false;
        Crop c = (Crop) o;
        return c.left == left && c.top == top && c.right == right && c.bottom == bottom;
    }

    @Override public int hashCode() { return ((left * 31 + top) * 31 + right) * 31 + bottom; }
}
