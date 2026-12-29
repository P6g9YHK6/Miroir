package com.miroir.bubble;

import android.content.Context;

import com.miroir.core.CameraLayout;
import com.miroir.core.Overlay;
import com.miroir.core.VideoMod;
import com.miroir.core.VideoStep;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The camera's bubble over the screen, as a step of the video composer: anywhere in the chain,
 * as many as wanted (one per camera, say). With the camera alone, its two cameras side by side
 * or one above the other.
 */
public final class BubbleLayout implements CameraLayout, VideoMod {
    /** In the order of {@link CameraLayout}'s corners, sizes, and the two cameras */
    static final List<String> CORNERS = Arrays.asList("tl", "tr", "bl", "br"), SIZES_NAMED = Arrays.asList("small", "medium", "large"),
        CAMERAS = Arrays.asList("main", "second");
    /** The bubble's width as a share of the stream's short side, for each size. */
    private static final float[] SIZES = {.22f, .3f, .4f};

    @Override public String id() { return "bubble"; }
    @Override public String label() { return "Camera bubble"; }
    /** It places what the camera module sends. */
    @Override public List<String> needs() { return Collections.singletonList("camera"); }
    @Override public String name(Context c) { return c.getString(R.string.bubble_name); }
    @Override public String hint(Context c) { return c.getString(R.string.bubble_hint); }
    @Override public VideoStep step() { return new Bubble(); }

    /** One bubble: "br medium main", the words in any order, a missing one its default. */
    static final class Bubble implements VideoStep {
        volatile int corner = BOTTOM_RIGHT, size = MEDIUM, camera;

        @Override public String value() { return CORNERS.get(corner) + " " + SIZES_NAMED.get(size) + " " + CAMERAS.get(camera); }

        @Override
        public void set(String value) {
            corner = BOTTOM_RIGHT;
            size = MEDIUM;
            camera = 0;
            for (String w : (value == null ? "" : value.trim()).split("\\s+")) {
                if (CORNERS.contains(w)) corner = CORNERS.indexOf(w);
                else if (SIZES_NAMED.contains(w)) size = SIZES_NAMED.indexOf(w);
                else if (CAMERAS.contains(w)) camera = CAMERAS.indexOf(w);
            }
        }

        @Override
        public String summary(Context c) {
            String s = picks(c).get(corner) + " · " + rows(c).get(0).get(size + 1);
            return camera == 1 ? s + " · " + c.getString(R.string.bubble_second) : s;
        }

        @Override
        public List<String> picks(Context c) {
            return Arrays.asList(c.getString(R.string.bubble_tl), c.getString(R.string.bubble_tr),
                c.getString(R.string.bubble_bl), c.getString(R.string.bubble_br));
        }

        @Override public int picked() { return corner; }

        @Override
        public void pick(int i) {
            if (i >= 0 && i < 4) corner = i;
        }

        @Override
        public List<List<String>> rows(Context c) {
            return Arrays.asList(
                Arrays.asList(c.getString(R.string.bubble_size), c.getString(R.string.bubble_small),
                    c.getString(R.string.bubble_medium), c.getString(R.string.bubble_large)),
                Arrays.asList(c.getString(R.string.bubble_camera), c.getString(R.string.bubble_main), c.getString(R.string.bubble_second)));
        }

        @Override public int rowPicked(int row) { return row == 0 ? size : camera; }

        @Override
        public void rowPick(int row, int i) {
            if (row == 0 && i >= 0 && i < 3) size = i;
            if (row == 1 && i >= 0 && i < 2) camera = i;
        }

        @Override public boolean draws() { return true; }
        @Override public boolean live() { return true; }

        @Override
        public void draw(Overlay o, long nowMs) {
            float[] r = round(bubble(o.width(), o.height(), corner, size));
            o.camera(camera, r[0], r[1], r[2], r[3], r[4]);
        }
    }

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
