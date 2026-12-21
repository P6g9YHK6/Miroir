package com.miroir;

import org.junit.Test;

import static com.miroir.AutoQuality.FPS;
import static com.miroir.AutoQuality.QUALITY;
import static com.miroir.AutoQuality.SIZE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AutoQualityTest {

    /** Quality 70, the whole screen, 60 fps. */
    private final AutoQuality a = new AutoQuality(70, 100, 60);

    private static final float SLOW = .5f, FINE = 1, BUSY = .95f, IDLE = 0, STILL = -1;

    private void calm(int looks) {
        for (int i = 0; i < looks; i++) a.step(FINE, IDLE);
    }

    @Test
    public void startsAtTheSettings() {
        assertEquals(70, a.quality());
        assertEquals(100, a.percent());
        assertEquals(60, a.fps());
    }

    @Test
    public void aSlowViewerCostsQualityFirst() {
        assertEquals(QUALITY, a.step(SLOW, IDLE));
        assertEquals(56, a.quality());
        assertEquals(100, a.percent());
        assertEquals(60, a.fps());
    }

    @Test
    public void aSlowViewerThenCostsSizeThenFrames() {
        int quality = 0;
        while (a.quality() > AutoQuality.FLOOR) { a.step(SLOW, IDLE); quality++; }
        assertTrue(quality > 3);
        assertEquals(SIZE, a.step(SLOW, IDLE));
        assertEquals(75, a.percent());
        // The new size settles before anything else is judged by it... but frames can still go
        assertEquals(FPS, a.step(SLOW, IDLE));
        for (int i = 0; i < AutoQuality.COOLDOWN; i++) a.step(SLOW, IDLE);
        for (int i = 0; i < 20; i++) a.step(SLOW, IDLE);
        assertEquals(AutoQuality.SIZE_FLOOR, a.percent());
        assertEquals(30, a.fps());
        assertEquals("nothing left to give", 0, a.step(SLOW, IDLE));
    }

    @Test
    public void aBusyPhoneCostsFramesFirstThenSizeThenQuality() {
        assertEquals(FPS, a.step(FINE, BUSY));
        assertEquals(45, a.fps());
        assertEquals(70, a.quality());
        a.step(FINE, BUSY);
        assertEquals(FPS, a.step(FINE, BUSY));
        assertEquals("half the setting at most", 30, a.fps());
        assertEquals(SIZE, a.step(FINE, BUSY));
        assertEquals(75, a.percent());
        assertEquals("the size settles first", QUALITY, a.step(FINE, BUSY));
    }

    @Test
    public void fewFramesDontGoUnderTen() {
        AutoQuality low = new AutoQuality(70, 100, 15);
        for (int i = 0; i < 10; i++) low.step(FINE, BUSY);
        assertEquals(10, low.fps());
        AutoQuality five = new AutoQuality(70, 100, 5);
        five.step(FINE, BUSY);
        assertEquals("under the floor already: left alone", 5, five.fps());
    }

    @Test
    public void aSliderUnderTheFloorStaysWhereItIs() {
        AutoQuality low = new AutoQuality(10, 100, 60);
        low.step(SLOW, IDLE);
        assertEquals(10, low.quality());
    }

    @Test
    public void comesBackInTheReverseOrderAndTheSizeLast() {
        for (int i = 0; i < 40; i++) a.step(SLOW, BUSY);
        assertEquals(AutoQuality.SIZE_FLOOR, a.percent());
        int raisedFps = 0, raisedQuality = 0, raisedSize = 0, look = 0, firstSize = -1, lastOther = -1;
        for (; look < 200; look++) {
            int c = a.step(FINE, IDLE);
            if (c == FPS) { raisedFps++; lastOther = look; }
            if (c == QUALITY) { raisedQuality++; lastOther = look; }
            if (c == SIZE) { raisedSize++; if (firstSize < 0) firstSize = look; }
        }
        assertEquals(70, a.quality());
        assertEquals(100, a.percent());
        assertEquals(60, a.fps());
        assertTrue(raisedFps > 0 && raisedQuality > 0 && raisedSize == 2);
        assertTrue("the size waits for frames and quality", firstSize > lastOther);
    }

    @Test
    public void theSizeWaitsHalfAMinuteOfCalm() {
        a.setLimits(70, 100, 60, QUALITY | FPS);
        a.step(SLOW, IDLE);
        assertEquals(75, a.percent());
        for (int i = 1; i < AutoQuality.CALM_FOR_SIZE; i++) assertEquals(0, a.step(FINE, IDLE));
        assertEquals(SIZE, a.step(FINE, IDLE));
        assertEquals(100, a.percent());
    }

    @Test
    public void aLockedValueNeverMoves() {
        a.setLimits(70, 100, 60, FPS);
        for (int i = 0; i < 40; i++) a.step(SLOW, BUSY);
        assertEquals(60, a.fps());
        assertEquals(AutoQuality.SIZE_FLOOR, a.percent());

        AutoQuality b = new AutoQuality(70, 100, 60);
        b.setLimits(70, 100, 60, SIZE);
        for (int i = 0; i < 40; i++) b.step(SLOW, BUSY);
        assertEquals(100, b.percent());
        assertEquals(30, b.fps());
        assertEquals(AutoQuality.FLOOR, b.quality());

        AutoQuality c = new AutoQuality(70, 100, 60);
        c.setLimits(70, 100, 60, QUALITY);
        assertEquals("a slow viewer goes to the size when quality is locked", SIZE, c.step(SLOW, IDLE));
        assertEquals(70, c.quality());
    }

    @Test
    public void lockingPutsTheValueBackAtTheSetting() {
        a.step(FINE, BUSY);
        assertEquals(45, a.fps());
        a.setLimits(70, 100, 60, FPS);
        assertEquals(60, a.fps());
    }

    @Test
    public void everythingLockedChangesNothing() {
        a.setLimits(70, 100, 60, QUALITY | SIZE | FPS);
        assertTrue(a.allLocked());
        for (int i = 0; i < 20; i++) assertEquals(0, a.step(SLOW, BUSY));
        assertFalse(new AutoQuality(70, 100, 60).allLocked());
    }

    @Test
    public void aStillScreenChangesNothing() {
        a.step(SLOW, IDLE);
        int dropped = a.quality();
        for (int i = 0; i < 10; i++) assertEquals(0, a.step(STILL, IDLE));
        assertEquals(dropped, a.quality());
    }

    @Test
    public void inBetweenHoldsAndStartsTheCalmOver() {
        a.step(SLOW, IDLE);
        int dropped = a.quality();
        a.step(FINE, IDLE);
        a.step(FINE, IDLE);
        a.step(.9f, IDLE);
        a.step(FINE, IDLE);
        a.step(FINE, IDLE);
        assertEquals(dropped, a.quality());
        calm(1);
        assertEquals(dropped + AutoQuality.STEP_UP, a.quality());
    }

    @Test
    public void lowerSettingsPullItDownAndHigherOnesAreClimbedTo() {
        a.setLimits(40, 75, 30, 0);
        assertEquals(40, a.quality());
        assertEquals(75, a.percent());
        assertEquals(30, a.fps());
        a.setLimits(90, 100, 60, 0);
        assertEquals(40, a.quality());
        calm(200);
        assertEquals(90, a.quality());
        assertEquals(100, a.percent());
        assertEquals(60, a.fps());
        a.reset();
        assertEquals(90, a.quality());
    }
}
