package com.miroir;

import com.miroir.core.VideoStep;

import java.util.List;

/**
 * How the compositor runs the video chain in as few full-frame passes as it can. Gray, flips and
 * turns commute with drawing over the picture, so a look after drawn steps is drawn into the
 * screen and into each overlay before it instead of taking the picture so far through one more
 * pass. Only a crop after something drawn needs a pass. Reused each frame, on the GL thread.
 * <p>
 * The source (the screen or the camera) fills the picture at its place in the chain, at its own
 * size: whatever the steps above it drew, cut or turned is covered. So they aren't run at all,
 * and with the source first (as in every chain that never moved it) the plan is the same.
 */
final class ChainPlan {

    /**
     * Look bits. SWAP trades the picture's x and y first, then the flips mirror: a quarter turn
     * clockwise is SWAP with FLIP_X, three quarters SWAP with FLIP_Y, a half both flips.
     */
    static final int GRAY = 1, FLIP_X = 2, FLIP_Y = 4, SWAP = 8;

    /** How many steps come before the source: none of them runs. */
    int from;
    /** The first step that draws (the size of the chain for none). */
    int first;
    /** The crops up to {@link #first}, cut off the screen at no cost. */
    Crop crop = Crop.NONE;
    /** The looks up to {@link #first}: how motion detection sees the screen. */
    int early;
    /** The screen's look: the early looks and every one after them up to the first pass. */
    int base;
    /** By step: the look its drawing goes through. */
    int[] drawLook = new int[0];
    /** By step: -1, or the look of the pass its crop needs (after the cut). */
    int[] passLook = new int[0];
    /** Full-frame passes per frame. */
    int passes;
    /** The last step with a pass: it goes into the stream. */
    int lastPass;
    /**
     * What the passes leave of the width and height of the picture the chain starts drawing in, as
     * shares; {@link #swapped} when its width ends up as the stream's height.
     */
    float keptX, keptY;
    boolean swapped;
    /** A pass turns a quarter: the picture is the other way round after it. */
    boolean passSwaps;

    /** {@code a}, then {@code b}. */
    static int combine(int a, int b) {
        // Swapped after it, a's flips are on the other axes
        if ((b & SWAP) != 0) a = (a & (GRAY | SWAP)) | ((a & FLIP_X) != 0 ? FLIP_Y : 0) | ((a & FLIP_Y) != 0 ? FLIP_X : 0);
        return ((a | b) & GRAY) | ((a ^ b) & (FLIP_X | FLIP_Y | SWAP));
    }

    static int look(VideoStep s) {
        int t = ((s.turn() % 360) + 360) % 360;
        int turned = t == 90 ? SWAP | FLIP_X : t == 180 ? FLIP_X | FLIP_Y : t == 270 ? SWAP | FLIP_Y : 0;
        return combine(turned, (s.gray() ? GRAY : 0) | (s.flipX() ? FLIP_X : 0) | (s.flipY() ? FLIP_Y : 0));
    }

    ChainPlan plan(List<VideoStep> steps) {
        return plan(steps, 0);
    }

    /** As {@link #plan(List)}, with the source under the first {@code source} steps. */
    ChainPlan plan(List<VideoStep> steps, int source) {
        int n = steps.size();
        from = Math.max(0, Math.min(n, source));
        if (drawLook.length < n) {
            drawLook = new int[n];
            passLook = new int[n];
        }
        int l = 0;
        Crop c = Crop.NONE;
        int f = from;
        for (; f < n; f++) {
            VideoStep s = steps.get(f);
            float[] e = s.crop();
            if (e != null) c = c.then(e, l);
            l = combine(l, look(s));
            if (s.draws()) break;
        }
        first = f;
        crop = c;
        early = l;
        passes = 0;
        lastPass = -1;
        keptX = keptY = 1;
        swapped = passSwaps = false;
        // Backwards: each drawing goes through the looks after it, up to the next pass
        int after = 0;
        for (int i = n - 1; i > f; i--) {
            VideoStep s = steps.get(i);
            drawLook[i] = after;
            after = combine(look(s), after);
            float[] e = s.crop();
            if (e != null) {
                passLook[i] = after;
                // What this pass cuts was the other way round before it turned
                if ((after & SWAP) != 0) {
                    float k = keptX;
                    keptX = keptY;
                    keptY = k;
                    swapped = !swapped;
                    passSwaps = true;
                }
                after = 0;
                passes++;
                if (lastPass < 0) lastPass = i;
                keptX *= 1 - e[0] - e[2];
                keptY *= 1 - e[1] - e[3];
            } else {
                passLook[i] = -1;
            }
        }
        if (f < n) {
            drawLook[f] = after;
            passLook[f] = -1;
        }
        base = combine(early, after);
        return this;
    }
}
