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
 * The camera's bubble over the picture, as a step of the video composer: anywhere in the chain,
 * as many as wanted (one per camera, say). A bubble of the second camera is what opens it.
 */
public final class BubbleLayout implements CameraLayout, VideoMod {
    /** In the order of {@link CameraLayout}'s corners, sizes, the two cameras, and the fixed turns */
    static final List<String> CORNERS = Arrays.asList("tl", "tr", "bl", "br"), SIZES_NAMED = Arrays.asList("small", "medium", "large"),
        CAMERAS = Arrays.asList("main", "second"), TURNS = Arrays.asList("0", "90", "180", "270");
    /** The bubble's width as a share of the stream's short side, for each size. */
    private static final float[] SIZES = {.22f, .3f, .4f};

    @Override public String id() { return "bubble"; }
    @Override public String label() { return "Camera bubble"; }
    /** It places what the camera module sends. */
    @Override public List<String> needs() { return Collections.singletonList("camera"); }
    @Override public String name(Context c) { return com.miroir.core.Words.get(c, "bubble_name"); }
    @Override public String hint(Context c) { return com.miroir.core.Words.get(c, "bubble_hint"); }
    @Override public VideoStep step() { return new Bubble(); }

    /**
     * One bubble: "br medium main", then its turn in degrees ("90") when fixed, the words in any
     * order, a missing one its default. Without a turn, it stays upright as the phone is held.
     */
    static final class Bubble implements VideoStep {
        volatile int corner = BOTTOM_RIGHT, size = MEDIUM, camera, turn = -1;

        @Override public String value() {
            String v = CORNERS.get(corner) + " " + SIZES_NAMED.get(size) + " " + CAMERAS.get(camera);
            return turn < 0 ? v : v + " " + turn;
        }

        @Override
        public void set(String value) {
            corner = BOTTOM_RIGHT;
            size = MEDIUM;
            camera = 0;
            turn = -1;
            for (String w : (value == null ? "" : value.trim()).split("\\s+")) {
                if (CORNERS.contains(w)) corner = CORNERS.indexOf(w);
                else if (SIZES_NAMED.contains(w)) size = SIZES_NAMED.indexOf(w);
                else if (CAMERAS.contains(w)) camera = CAMERAS.indexOf(w);
                else if (TURNS.contains(w)) turn = Integer.parseInt(w);
                else if ("auto".equals(w)) turn = -1;
            }
        }

        @Override
        public String summary(Context c) {
            String s = picks(c).get(corner) + " · " + rows(c).get(0).get(size + 1);
            if (camera == 1) s += " · " + com.miroir.core.Words.get(c, "bubble_second");
            return turn < 0 ? s : s + " · " + turn + "°";
        }

        @Override
        public List<String> picks(Context c) {
            return Arrays.asList(com.miroir.core.Words.get(c, "bubble_tl"), com.miroir.core.Words.get(c, "bubble_tr"),
                com.miroir.core.Words.get(c, "bubble_bl"), com.miroir.core.Words.get(c, "bubble_br"));
        }

        @Override public int picked() { return corner; }

        @Override
        public void pick(int i) {
            if (i >= 0 && i < 4) corner = i;
        }

        @Override
        public List<List<String>> rows(Context c) {
            return Arrays.asList(
                Arrays.asList(com.miroir.core.Words.get(c, "bubble_size"), com.miroir.core.Words.get(c, "bubble_small"),
                    com.miroir.core.Words.get(c, "bubble_medium"), com.miroir.core.Words.get(c, "bubble_large")),
                Arrays.asList(com.miroir.core.Words.get(c, "bubble_camera"), com.miroir.core.Words.get(c, "bubble_main"), com.miroir.core.Words.get(c, "bubble_second")),
                Arrays.asList(com.miroir.core.Words.get(c, "bubble_turn"), com.miroir.core.Words.get(c, "bubble_turn_auto"), "0°", "90°", "180°", "270°"));
        }

        @Override public int rowPicked(int row) { return row == 0 ? size : row == 1 ? camera : turn < 0 ? 0 : turn / 90 + 1; }

        @Override
        public void rowPick(int row, int i) {
            if (row == 0 && i >= 0 && i < 3) size = i;
            if (row == 1 && i >= 0 && i < 2) camera = i;
            if (row == 2 && i >= 0 && i < 5) turn = i == 0 ? -1 : (i - 1) * 90;
        }

        @Override public boolean draws() { return true; }
        @Override public boolean live() { return true; }

        @Override
        public void draw(Overlay o, long nowMs) {
            float[] r = round(bubble(o.width(), o.height(), corner, size));
            o.camera(camera, r[0], r[1], r[2], r[3], r[4], turn);
        }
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

    private static float[] round(float[] r) { return new float[]{r[0], r[1], r[2], r[3], r[2] * .12f}; }
}
