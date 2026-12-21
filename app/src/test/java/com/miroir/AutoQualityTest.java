package com.miroir;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AutoQualityTest {

    private final AutoQuality q = new AutoQuality(70);

    @Test
    public void startsAtTheSlider() {
        assertEquals(70, q.now());
    }

    @Test
    public void dropsWhenAViewerFallsBehind() {
        assertTrue(q.step(.5f, 0));
        assertEquals(56, q.now());
    }

    @Test
    public void dropsWhenThePhoneCantKeepUp() {
        assertTrue(q.step(1, .95f));
        assertTrue(q.now() < 70);
    }

    @Test
    public void neverGoesUnderTheFloor() {
        for (int i = 0; i < 50; i++) q.step(0, 0);
        assertEquals(AutoQuality.FLOOR, q.now());
    }

    @Test
    public void aSliderUnderTheFloorStaysWhereItIs() {
        AutoQuality low = new AutoQuality(10);
        for (int i = 0; i < 5; i++) low.step(0, 0);
        assertEquals(10, low.now());
    }

    @Test
    public void climbsBackSlowlyAndNeverOverTheSlider() {
        q.step(0, 0);
        int dropped = q.now();
        assertFalse(q.step(1, 0));
        assertFalse(q.step(1, 0));
        assertTrue(q.step(1, 0));
        assertEquals(dropped + AutoQuality.STEP_UP, q.now());
        for (int i = 0; i < 100; i++) q.step(1, 0);
        assertEquals(70, q.now());
    }

    @Test
    public void aStillScreenChangesNothing() {
        q.step(0, 0);
        int dropped = q.now();
        for (int i = 0; i < 10; i++) assertFalse(q.step(-1, 0));
        assertEquals(dropped, q.now());
    }

    @Test
    public void inBetweenHoldsAndStartsTheCalmOver() {
        q.step(0, 0);
        int dropped = q.now();
        q.step(1, 0);
        q.step(1, 0);
        q.step(.9f, 0);
        q.step(1, 0);
        q.step(1, 0);
        assertEquals(dropped, q.now());
    }

    @Test
    public void aLowerSliderPullsItDown() {
        q.setCeiling(40);
        assertEquals(40, q.now());
        q.setCeiling(90);
        assertEquals(40, q.now());
        q.reset();
        assertEquals(90, q.now());
    }
}
