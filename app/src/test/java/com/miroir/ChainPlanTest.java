package com.miroir;

import android.content.Context;

import com.miroir.core.VideoStep;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The plan against the chain run step by step, on a small picture in plain Java: same pixels.
 * The GL code itself is checked on a device (scripts/device-smoke-test.sh, chain order).
 */
public class ChainPlanTest {

    /** Wider than tall, so a quarter turn shows. */
    static final int W = 64, H = 32;

    /** A test step: a look, a turn, a crop and an overlay at a corner, as asked. */
    static final class S implements VideoStep {
        boolean gray, fx, fy, draws, right;
        int turn;
        float[] crop;

        @Override public String value() { return ""; }
        @Override public void set(String value) {}
        @Override public String summary(Context c) { return ""; }
        @Override public boolean gray() { return gray; }
        @Override public boolean flipX() { return fx; }
        @Override public boolean flipY() { return fy; }
        @Override public int turn() { return turn; }
        @Override public float[] crop() { return crop; }
        @Override public boolean draws() { return draws; }
    }

    static S gray() { S s = new S(); s.gray = true; return s; }
    static S flipX() { S s = new S(); s.fx = true; return s; }
    static S flipY() { S s = new S(); s.fy = true; return s; }
    static S stamp() { S s = new S(); s.draws = true; return s; }
    static S bubble() { S s = new S(); s.draws = true; s.right = true; return s; }
    static S turn(int degrees) { S s = new S(); s.turn = degrees; return s; }
    static S crop(float l, float t, float r, float b) { S s = new S(); s.crop = new float[]{l, t, r, b}; return s; }

    // Pictures: [height][width] of rgb, -1 for nothing (in an overlay's layer)

    static int[][] screen() {
        int[][] p = new int[H][W];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) p[y][x] = (x * 4) << 16 | (y * 4) << 8 | (x * 7 + y * 3) & 0xff;
        return p;
    }

    static int[][] gray(int[][] p) {
        int[][] o = new int[p.length][];
        for (int y = 0; y < p.length; y++) {
            o[y] = new int[p[y].length];
            for (int x = 0; x < p[y].length; x++) {
                int c = p[y][x];
                if (c < 0) { o[y][x] = c; continue; }
                int v = ((c >> 16 & 0xff) * 299 + (c >> 8 & 0xff) * 587 + (c & 0xff) * 114) / 1000;
                o[y][x] = v << 16 | v << 8 | v;
            }
        }
        return o;
    }

    /** Swapped (x for y), then flipped: each pixel out comes from the flip undone, then the swap. */
    static int[][] look(int[][] p, int l) {
        if ((l & ChainPlan.GRAY) != 0) p = gray(p);
        boolean swap = (l & ChainPlan.SWAP) != 0;
        int h = swap ? p[0].length : p.length, w = swap ? p.length : p[0].length;
        int[][] o = new int[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int ux = (l & ChainPlan.FLIP_X) != 0 ? w - 1 - x : x, uy = (l & ChainPlan.FLIP_Y) != 0 ? h - 1 - y : y;
            o[y][x] = swap ? p[ux][uy] : p[uy][ux];
        }
        return o;
    }

    /** Turning a picture by hand, the plain way: a quarter clockwise. */
    static int[][] quarter(int[][] p) {
        int h = p.length, w = p[0].length;
        int[][] o = new int[w][h];
        for (int y = 0; y < w; y++) for (int x = 0; x < h; x++) o[y][x] = p[h - 1 - x][y];
        return o;
    }

    static int[][] cut(int[][] p, float[] e) {
        int h = p.length, w = p[0].length;
        int x0 = Math.round(e[0] * w), x1 = w - Math.round(e[2] * w), y0 = Math.round(e[1] * h), y1 = h - Math.round(e[3] * h);
        int[][] o = new int[y1 - y0][];
        for (int y = y0; y < y1; y++) o[y - y0] = Arrays.copyOfRange(p[y], x0, x1);
        return o;
    }

    /** The step's overlay alone, over nothing, at its corner of a {@code w} by {@code h} picture. */
    static int[][] layer(S s, int w, int h) {
        int[][] o = new int[h][w];
        for (int[] row : o) Arrays.fill(row, -1);
        int ox = s.right ? w - 4 : 1, oy = s.right ? 1 : h - 3;
        for (int y = 0; y < 2; y++) for (int x = 0; x < 3; x++) o[oy + y][ox + x] = (s.right ? 250 : 200) << 16 | (50 + 60 * x) << 8 | 10 + 90 * y;
        return o;
    }

    static int[][] over(int[][] p, int[][] layer) {
        for (int y = 0; y < p.length; y++) for (int x = 0; x < p[y].length; x++) if (layer[y][x] >= 0) p[y][x] = layer[y][x];
        return p;
    }

    /**
     * The chain as it reads: each step's crop, look, then drawing, one after another. The steps
     * above the source work on a black picture the screen's size; then the source fills the
     * picture anew, at its own size, over whatever they made.
     */
    static int[][] stepByStep(List<VideoStep> steps, int source) {
        int[][] p = new int[H][W];
        for (int i = 0; i < steps.size(); i++) {
            if (i == source) p = screen();
            S s = (S) steps.get(i);
            if (s.crop != null) p = cut(p, s.crop);
            p = look(p, ChainPlan.look(s));
            if (s.draws) p = over(p, layer(s, p[0].length, p.length));
        }
        return source >= steps.size() ? screen() : p;
    }

    /** The size the plan starts drawing at: the screen once cut and looked. */
    static int startW, startH;

    /**
     * As the compositor runs it: the screen cut and looked once, overlays laid out before their
     * looks (a swap lays them out the other way round) and drawn through them, passes for crops.
     */
    static int[][] planned(List<VideoStep> steps, ChainPlan c, int source) {
        c.plan(steps, source);
        com.miroir.core.Cut k = c.crop;
        int[][] p = cut(screen(), new float[]{k.left / 100, k.top / 100, k.right / 100, k.bottom / 100});
        p = look(p, c.base);
        startW = p[0].length;
        startH = p.length;
        for (int i = c.first; i < steps.size(); i++) {
            S s = (S) steps.get(i);
            if (c.passLook[i] >= 0) p = look(cut(p, s.crop), c.passLook[i]);
            if (!s.draws) continue;
            boolean swap = (c.drawLook[i] & ChainPlan.SWAP) != 0;
            int w = p[0].length, h = p.length;
            p = over(p, look(swap ? layer(s, h, w) : layer(s, w, h), c.drawLook[i]));
        }
        return p;
    }

    static void assertSame(List<VideoStep> steps, ChainPlan c) {
        assertSame(steps, c, 0);
    }

    static void assertSame(List<VideoStep> steps, ChainPlan c, int source) {
        int[][] want = stepByStep(steps, source), got = planned(steps, c, source);
        assertEquals(want.length, got.length);
        for (int y = 0; y < want.length; y++) assertArrayEquals("row " + y, want[y], got[y]);
        // The compositor sizes the start from the stream's size: it must come out as the plan says
        int outW = want[0].length, outH = want.length;
        assertEquals(startW, (c.swapped ? outH : outW) / c.keptX, .001);
        assertEquals(startH, (c.swapped ? outW : outH) / c.keptY, .001);
    }

    static List<VideoStep> chain(VideoStep... s) { return Arrays.asList(s); }

    @Test
    public void looksAfterDrawingsNeedNoPass() {
        ChainPlan c = new ChainPlan();
        List<VideoStep> l = chain(stamp(), gray());
        assertEquals(0, c.plan(l).passes);
        assertEquals(ChainPlan.GRAY, c.drawLook[0]);
        assertSame(l, c);
        l = chain(stamp(), flipX(), bubble(), gray(), flipX());
        assertEquals(0, c.plan(l).passes);
        assertEquals(ChainPlan.GRAY, c.base);
        assertEquals(ChainPlan.GRAY, c.drawLook[0]);
        assertEquals(ChainPlan.GRAY | ChainPlan.FLIP_X, c.drawLook[2]);
        assertSame(l, c);
    }

    @Test
    public void onlyCropsAfterDrawingsPass() {
        ChainPlan c = new ChainPlan();
        assertEquals(0, c.plan(chain(crop(0, 0, .5f, 0), stamp(), flipY())).passes);
        List<VideoStep> l = chain(stamp(), crop(0, 0, 0, .25f), flipX(), bubble(), crop(.5f, 0, 0, 0), gray());
        c.plan(l);
        assertEquals(2, c.passes);
        assertEquals(4, c.lastPass);
        assertEquals(ChainPlan.FLIP_X, c.passLook[1]);
        assertEquals(ChainPlan.GRAY, c.passLook[4]);
        assertEquals(.5f, c.keptX, 0);
        assertEquals(.75f, c.keptY, 0);
        assertSame(l, c);
    }

    @Test
    public void motionSeesTheEarlyLooksOnly() {
        ChainPlan c = new ChainPlan().plan(chain(flipX(), bubble(), gray()));
        assertEquals(ChainPlan.FLIP_X, c.early);
        assertEquals(ChainPlan.FLIP_X | ChainPlan.GRAY, c.base);
    }

    /** The look bits turn a picture the way it turns by hand. */
    @Test
    public void aTurnIsTheTurnByHand() {
        int[][] p = screen();
        assertSame2(quarter(p), look(p, ChainPlan.look(turn(90))));
        assertSame2(quarter(quarter(p)), look(p, ChainPlan.look(turn(180))));
        assertSame2(quarter(quarter(quarter(p))), look(p, ChainPlan.look(turn(270))));
        assertEquals(ChainPlan.look(turn(180)), ChainPlan.combine(ChainPlan.look(turn(90)), ChainPlan.look(turn(90))));
        assertEquals(0, ChainPlan.combine(ChainPlan.look(turn(90)), ChainPlan.look(turn(270))));
    }

    static void assertSame2(int[][] want, int[][] got) {
        assertEquals(want.length, got.length);
        for (int y = 0; y < want.length; y++) assertArrayEquals("row " + y, want[y], got[y]);
    }

    /** A turn needs no pass anywhere; a quarter one swaps the sides the start is sized by. */
    @Test
    public void turnsNeedNoPass() {
        ChainPlan c = new ChainPlan();
        List<VideoStep> l = chain(turn(90), stamp());
        assertEquals(0, c.plan(l).passes);
        assertEquals(ChainPlan.SWAP | ChainPlan.FLIP_X, c.base);
        assertSame(l, c);
        l = chain(stamp(), turn(90), bubble(), turn(180));
        assertEquals(0, c.plan(l).passes);
        assertEquals(ChainPlan.SWAP | ChainPlan.FLIP_Y, c.drawLook[0]);
        assertSame(l, c);
        // A quarter turn after a crop that needs a pass: the pass turns, the start is the other way round
        l = chain(stamp(), crop(0, 0, .5f, 0), turn(270), bubble());
        c.plan(l);
        assertEquals(1, c.passes);
        assertTrue(c.swapped && c.passSwaps);
        assertEquals(.5f, c.keptX, 0);
        assertEquals(1, c.keptY, 0);
        assertSame(l, c);
        // Before the crop, the turn is the screen's and the overlay's: the pass doesn't turn
        l = chain(stamp(), turn(270), crop(0, 0, .5f, 0), bubble());
        c.plan(l);
        assertTrue(!c.swapped && !c.passSwaps);
        assertSame(l, c);
    }

    /** A crop after a turn cuts the turned picture's edge: the screen's bottom after a quarter clockwise. */
    @Test
    public void aCropAfterATurnCutsWhatShows() {
        ChainPlan c = new ChainPlan().plan(chain(turn(90), crop(.25f, 0, 0, 0)));
        assertEquals(com.miroir.core.Cut.of(0, 0, 0, 25), c.crop);
        assertSame(chain(turn(90), crop(.25f, 0, 0, 0)), c);
    }

    /** Above the source, a step is covered: nothing of it runs, and the screen shows as it is. */
    @Test
    public void stepsAboveTheSourceAreCovered() {
        ChainPlan c = new ChainPlan();
        List<VideoStep> l = chain(stamp(), bubble());
        c.plan(l, 2);
        assertEquals(2, c.first);
        assertEquals(0, c.base);
        assertSame(l, c, 2);
        assertSame2(screen(), planned(l, c, 2));
        // The stamp stays covered; the gray under the source grays the screen
        l = chain(stamp(), gray());
        c.plan(l, 1);
        assertEquals(ChainPlan.GRAY, c.base);
        assertEquals(2, c.first);
        assertSame(l, c, 1);
        // A crop and a turn above it cut and turn nothing that shows: no pass, the stream as the screen
        l = chain(crop(.5f, 0, 0, 0), turn(90), bubble(), stamp());
        c.plan(l, 3);
        assertEquals(0, c.passes);
        assertEquals(com.miroir.core.Cut.NONE, c.crop);
        assertEquals(1, c.keptX, 0);
        assertTrue(!c.swapped);
        assertSame(l, c, 3);
    }

    /** With the source first, the plan is the one without it, to the bit. */
    @Test
    public void theSourceFirstPlansAsBefore() {
        ChainPlan a = new ChainPlan(), b = new ChainPlan();
        List<VideoStep> l = chain(stamp(), crop(0, 0, 0, .25f), flipX(), bubble(), crop(.5f, 0, 0, 0), gray());
        a.plan(l);
        b.plan(l, 0);
        assertPlansEqual(a, b, 0);
    }

    static void assertPlansEqual(ChainPlan a, ChainPlan b, int shift) {
        assertEquals(a.first + shift, b.first);
        assertEquals(a.crop, b.crop);
        assertEquals(a.early, b.early);
        assertEquals(a.base, b.base);
        assertEquals(a.passes, b.passes);
        assertEquals(a.lastPass < 0 ? -1 : a.lastPass + shift, b.lastPass);
        assertEquals(a.keptX, b.keptX, 0);
        assertEquals(a.keptY, b.keptY, 0);
        assertEquals(a.swapped, b.swapped);
        assertEquals(a.passSwaps, b.passSwaps);
    }

    @Test
    public void randomChainsMatchStepByStep() {
        Random r = new Random(7), places = new Random(11);
        ChainPlan c = new ChainPlan(), alone = new ChainPlan();
        for (int n = 0; n < 4000; n++) {
            List<VideoStep> l = new ArrayList<>();
            int len = r.nextInt(8), crops = 0;
            for (int i = 0; i < len; i++) {
                switch (r.nextInt(7)) {
                    case 0: l.add(gray()); break;
                    case 1: l.add(flipX()); break;
                    case 2: l.add(flipY()); break;
                    case 3: l.add(stamp()); break;
                    case 4: l.add(bubble()); break;
                    case 5: l.add(turn(90 * (1 + r.nextInt(3)))); break;
                    default:
                        // Dyadic shares, at most three: the 64 by 32 picture cuts exactly
                        if (crops++ < 3) {
                            float[] e = new float[4];
                            e[r.nextInt(4)] = r.nextBoolean() ? .25f : .5f;
                            l.add(crop(e[0], e[1], e[2], e[3]));
                        }
                }
            }
            assertSame(l, c);
            // The source anywhere: the same pixels, and the plan of the steps under it alone
            int source = places.nextInt(l.size() + 1);
            assertSame(l, c, source);
            alone.plan(l.subList(source, l.size()));
            assertPlansEqual(alone, c, source);
        }
    }
}
