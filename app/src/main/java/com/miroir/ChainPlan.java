package com.miroir;

import com.miroir.core.VideoStep;

import java.util.List;

/**
 * How the compositor runs the video chain in as few full-frame passes as it can. Gray and flips
 * commute with drawing over the picture, so a look after drawn steps is drawn into the screen and
 * into each overlay before it instead of taking the picture so far through one more pass. Only a
 * crop after something drawn needs a pass. Reused each frame, on the GL thread.
 */
final class ChainPlan {

    /** Look bits. */
    static final int GRAY = 1, FLIP_X = 2, FLIP_Y = 4;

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
    /** What the passes leave of the picture's width and height, as shares. */
    float keptX, keptY;

    static int combine(int a, int b) {
        return ((a | b) & GRAY) | ((a ^ b) & (FLIP_X | FLIP_Y));
    }

    static int look(VideoStep s) {
        return (s.gray() ? GRAY : 0) | (s.flipX() ? FLIP_X : 0) | (s.flipY() ? FLIP_Y : 0);
    }

    ChainPlan plan(List<VideoStep> steps) {
        int n = steps.size();
        if (drawLook.length < n) {
            drawLook = new int[n];
            passLook = new int[n];
        }
        int l = 0;
        Crop c = Crop.NONE;
        int f = 0;
        for (; f < n; f++) {
            VideoStep s = steps.get(f);
            float[] e = s.crop();
            if (e != null) c = c.then(e, (l & FLIP_X) != 0, (l & FLIP_Y) != 0);
            l = combine(l, look(s));
            if (s.draws()) break;
        }
        first = f;
        crop = c;
        early = l;
        passes = 0;
        lastPass = -1;
        keptX = keptY = 1;
        // Backwards: each drawing goes through the looks after it, up to the next pass
        int after = 0;
        for (int i = n - 1; i > f; i--) {
            VideoStep s = steps.get(i);
            drawLook[i] = after;
            after = combine(look(s), after);
            float[] e = s.crop();
            if (e != null) {
                passLook[i] = after;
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
