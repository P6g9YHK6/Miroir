package com.miroir;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MotionDetectorTest {

    private static final int W = 64, H = 48;

    /** A grey picture with a little sensor noise, and a bright square of {@code side} at {@code x}. */
    private static byte[] picture(Random noise, int x, int side, int base) {
        byte[] p = new byte[W * H];
        for (int i = 0; i < p.length; i++) p[i] = (byte) (base + noise.nextInt(9) - 4);
        for (int y = 10; y < 10 + side && y < H; y++) {
            for (int c = x; c < x + side && c < W; c++) p[y * W + c] = (byte) Math.min(255, base + 120);
        }
        return p;
    }

    private static MotionDetector detector(int sensitivity) {
        MotionDetector d = new MotionDetector();
        d.setSensitivity(sensitivity);
        d.setHoldMs(2_000);
        return d;
    }

    @Test
    public void aStillPictureWithNoiseIsNotMotion() {
        Random r = new Random(1);
        MotionDetector d = detector(100);
        for (int t = 0; t < 40; t++) d.update(picture(r, 5, 12, 100), W, H, t * 250L);
        assertFalse(d.motion());
    }

    @Test
    public void theWholePictureGettingBrighterIsNotMotion() {
        Random r = new Random(2);
        MotionDetector d = detector(100);
        for (int t = 0; t < 20; t++) d.update(picture(r, 5, 12, 60 + t * 5), W, H, t * 250L);
        assertFalse(d.motion());
    }

    @Test
    public void aMovingSquareIsMotion() {
        Random r = new Random(3);
        MotionDetector d = detector(50);
        boolean started = false;
        for (int t = 0; t < 10; t++) started |= d.update(picture(r, (t * 13) % 48, 16, 80), W, H, t * 250L);
        assertTrue(started);
        assertTrue(d.motion());
    }

    @Test
    public void sensitivityDecidesWhetherASmallMovementCounts() {
        Random r = new Random(4);
        MotionDetector low = detector(1), high = detector(100);
        for (int t = 0; t < 10; t++) {
            byte[] p = picture(r, (t * 7) % 56, 5, 80);
            low.update(p, W, H, t * 250L);
            high.update(p, W, H, t * 250L);
        }
        assertFalse(low.motion());
        assertTrue(high.motion());
    }

    @Test
    public void aNewSensitivityAppliesAtOnce() {
        Random r = new Random(5);
        MotionDetector d = detector(1);
        for (int t = 0; t < 6; t++) d.update(picture(r, (t * 7) % 56, 5, 80), W, H, t * 250L);
        assertFalse(d.motion());
        d.setSensitivity(100);
        for (int t = 6; t < 10; t++) d.update(picture(r, (t * 7) % 56, 5, 80), W, H, t * 250L);
        assertTrue(d.motion());
    }

    @Test
    public void motionEndsAfterTheHoldTime() {
        Random r = new Random(6);
        MotionDetector d = detector(50);
        long t = 0;
        for (int i = 0; i < 6; i++, t += 250) d.update(picture(r, (i * 13) % 48, 16, 80), W, H, t);
        assertTrue(d.motion());
        long lastMove = t - 250;
        assertFalse(d.check(lastMove + 1_500));
        assertTrue(d.motion());
        assertTrue(d.check(lastMove + 2_000));
        assertFalse(d.motion());
    }

    @Test
    public void thresholdsGoFromLargeToSmall() {
        assertTrue(MotionDetector.threshold(1) > MotionDetector.threshold(50));
        assertTrue(MotionDetector.threshold(50) > MotionDetector.threshold(100));
        assertEquals(.002f, MotionDetector.threshold(100), 1e-6);
    }

    @Test
    public void theMarkIsTheLowestSensitivityThatCatchesIt() {
        assertEquals(1, MotionDetector.sensitivityToCatch(.9f));
        assertEquals(-1, MotionDetector.sensitivityToCatch(.001f));
        int s = MotionDetector.sensitivityToCatch(.05f);
        assertTrue(.05f >= MotionDetector.threshold(s));
        assertTrue(.05f < MotionDetector.threshold(s - 1));
    }

    @Test
    public void stampIsTheLocalDateAndTime() {
        java.util.TimeZone zurich = java.util.TimeZone.getTimeZone("Europe/Zurich");
        // 2026-12-23 13:05:09 UTC
        String text = com.miroir.stamp.StampMod.text(1798031109000L, java.util.Locale.UK, zurich);
        assertTrue(text, text.contains("2026"));
        assertTrue(text, text.contains("14:05:09"));
    }

    /** A door left open: movement at first, then the new picture is the background, even sampled once a second. */
    @Test
    public void somethingLeftInANewPlaceStopsBeingMotion() {
        Random r = new Random(9);
        MotionDetector d = detector(90);
        long t = 0;
        for (int i = 0; i < 4; i++, t += 1000) d.update(picture(r, 70, 16, 80), W, H, t);
        for (int i = 0; i < 3; i++, t += 1000) d.update(picture(r, 10, 30, 80), W, H, t);
        assertTrue(d.motion());
        for (int i = 0; i < 4; i++, t += 1000) d.update(picture(r, 10, 30, 80), W, H, t);
        assertTrue("level " + d.level(), d.level() < d.threshold());
        for (int i = 0; i < 3; i++, t += 1000) d.update(picture(r, 10, 30, 80), W, H, t);
        assertFalse(d.motion());
    }
}
