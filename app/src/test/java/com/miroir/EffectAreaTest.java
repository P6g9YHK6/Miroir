package com.miroir;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;

/** An area 10 % in and 20 % down, 30 % wide and 40 % high, of a 100 by 200 layout, for every look. */
public class EffectAreaTest {
    private static int[] box(int look, int vw, int vh) { return EffectArea.box(10, 40, 30, 80, 100, 200, look, vw, vh); }

    @Test
    public void upright() {
        // GL rows go up: its top 20 % down is 80 % up
        assertArrayEquals(new int[]{10, 80, 30, 80}, box(0, 100, 200));
    }

    @Test
    public void mirroredAcross() { assertArrayEquals(new int[]{60, 80, 30, 80}, box(ChainPlan.FLIP_X, 100, 200)); }

    @Test
    public void mirroredDown() { assertArrayEquals(new int[]{10, 40, 30, 80}, box(ChainPlan.FLIP_Y, 100, 200)); }

    @Test
    public void halfATurn() { assertArrayEquals(new int[]{60, 40, 30, 80}, box(ChainPlan.FLIP_X | ChainPlan.FLIP_Y, 100, 200)); }

    @Test
    public void aQuarterTurnClockwise() {
        // Its top left corner goes to the top right of the 200 by 100 picture
        assertArrayEquals(new int[]{80, 60, 80, 30}, box(ChainPlan.SWAP | ChainPlan.FLIP_X, 200, 100));
    }

    @Test
    public void threeQuarters() { assertArrayEquals(new int[]{40, 10, 80, 30}, box(ChainPlan.SWAP | ChainPlan.FLIP_Y, 200, 100)); }

    @Test
    public void swappedAlone() { assertArrayEquals(new int[]{40, 60, 80, 30}, box(ChainPlan.SWAP, 200, 100)); }

    @Test
    public void swappedAndTurnedHalf() {
        assertArrayEquals(new int[]{80, 10, 80, 30}, box(ChainPlan.SWAP | ChainPlan.FLIP_X | ChainPlan.FLIP_Y, 200, 100));
    }

    @Test
    public void grayChangesNothingAndASmallerViewportScales() {
        assertArrayEquals(new int[]{10, 80, 30, 80}, box(ChainPlan.GRAY, 100, 200));
        assertArrayEquals(new int[]{6, 19, 20, 19}, EffectArea.box(10, 40, 30, 80, 100, 200, 0, 64, 48));
    }

    @Test
    public void partlyOutsideIsCutAndWhollyOutsideIsNothing() {
        assertArrayEquals(new int[]{0, 160, 20, 40}, EffectArea.box(-30, 0, 50, 40, 100, 200, 0, 100, 200));
        assertNull(EffectArea.box(120, 0, 50, 40, 100, 200, 0, 100, 200));
        assertNull(EffectArea.box(10, 10, 0, 40, 100, 200, 0, 100, 200));
    }
}
