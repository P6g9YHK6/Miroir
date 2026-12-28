package com.miroir.bubble;

import com.miroir.core.CameraLayout;

import java.util.Collections;
import java.util.List;

/** The camera's bubble over the screen, and two cameras side by side or one above the other. */
public final class BubbleLayout implements CameraLayout {
    /** The bubble's width as a share of the stream's short side, for each size. */
    private static final float[] SIZES = {.22f, .3f, .4f};

    @Override public String id() { return "bubble"; }
    @Override public String label() { return "Camera bubble"; }
    /** It places what the camera module sends. */
    @Override public List<String> needs() { return Collections.singletonList("camera"); }

    @Override public float[][] place(int mode, int layout, boolean two, int w, int h, int corner, int size, float a1, float a2) {
        return at(mode, layout, two, w, h, corner, size, a1, a2);
    }

    /** The bubble's place in a {@code w} by {@code h} stream: left, top, width, height in pixels. */
    static float[] bubble(int w, int h, int corner, int size) {
        float shortSide = Math.min(w, h);
        float bw = shortSide * SIZES[size];
        // Upright in an upright stream, lying down in a wide one
        float bh = h > w ? bw * 4 / 3 : bw * 3 / 4;
        float margin = shortSide * .04f;
        boolean left = corner == TOP_LEFT || corner == BOTTOM_LEFT, top = corner == TOP_LEFT || corner == TOP_RIGHT;
        return new float[]{left ? margin : w - bw - margin, top ? margin : h - bh - margin, bw, bh};
    }

    /**
     * Where the camera goes, and the second one when {@code two}: left, top, width, height and the
     * corner radius, in a {@code w} by {@code h} stream. Bubbles and the camera alone are filled
     * (cropped); side by side and one above the other, each camera shows whole at its own shape
     * {@code a1} and {@code a2}, with bars.
     */
    static float[][] at(int mode, int layout, boolean two, int w, int h, int corner, int size, float a1, float a2) {
        if (mode != INSTEAD) {
            float[] b = round(bubble(w, h, corner, size));
            // The second bubble goes across from the first, on the same edge
            int across = corner == TOP_LEFT ? TOP_RIGHT : corner == TOP_RIGHT ? TOP_LEFT : corner == BOTTOM_LEFT ? BOTTOM_RIGHT : BOTTOM_LEFT;
            return new float[][]{b, two ? round(bubble(w, h, across, size)) : null};
        }
        float[] full = {0, 0, w, h, 0};
        if (!two) return new float[][]{full, null};
        if (layout == SIDE) return new float[][]{within(0, 0, w / 2f, h, a1), within(w / 2f, 0, w / 2f, h, a2)};
        if (layout == STACK) return new float[][]{within(0, 0, w, h / 2f, a1), within(0, h / 2f, w, h / 2f, a2)};
        return new float[][]{full, round(bubble(w, h, corner, size))};
    }

    private static float[] round(float[] r) { return new float[]{r[0], r[1], r[2], r[3], r[2] * .12f}; }

    /** The biggest box of shape {@code aspect} centred in the given one. */
    private static float[] within(float x, float y, float w, float h, float aspect) {
        if (w / h > aspect) { float bw = h * aspect; return new float[]{x + (w - bw) / 2, y, bw, h, 0}; }
        float bh = w / aspect;
        return new float[]{x, y + (h - bh) / 2, w, bh, 0};
    }

}
