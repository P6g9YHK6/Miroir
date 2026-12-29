package com.miroir;

/** Where an effect's area, laid out as the chain draws, lands in the picture's pixels. */
final class EffectArea {
    private EffectArea() {}

    /**
     * The area x, y, w by h, from the top left of an {@code lw} by {@code lh} layout, through the
     * look {@code look} (see {@link ChainPlan}), in a viewport {@code vw} by {@code vh}: left,
     * bottom, width and height in its pixels, rows going up as GL counts them; null when nothing
     * of it is in the picture. Mirrors the compositor's vertex shader.
     */
    static int[] box(float x, float y, float w, float h, float lw, float lh, int look, int vw, int vh) {
        float[] a = corner(x, y, lw, lh, look), b = corner(x + w, y + h, lw, lh, look);
        int left = Math.max(0, Math.round(Math.min(a[0], b[0]) * vw));
        int right = Math.min(vw, Math.round(Math.max(a[0], b[0]) * vw));
        int bottom = Math.max(0, Math.round(Math.min(a[1], b[1]) * vh));
        int top = Math.min(vh, Math.round(Math.max(a[1], b[1]) * vh));
        if (right <= left || top <= bottom) return null;
        return new int[]{left, bottom, right - left, top - bottom};
    }

    /** A point of the layout, 0 to 1 across the viewport and up it. */
    private static float[] corner(float px, float py, float lw, float lh, int look) {
        float nx = px / lw * 2 - 1, ny = py / lh * 2 - 1;
        if ((look & ChainPlan.SWAP) != 0) {
            float t = nx;
            nx = ny;
            ny = t;
        }
        if ((look & ChainPlan.FLIP_X) != 0) nx = -nx;
        if ((look & ChainPlan.FLIP_Y) != 0) ny = -ny;
        return new float[]{(nx + 1) / 2, (1 - ny) / 2};
    }
}
