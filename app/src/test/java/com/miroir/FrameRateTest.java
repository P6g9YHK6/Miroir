package com.miroir;

import static org.junit.Assert.assertEquals;

import java.util.Locale;

import org.junit.Test;

public class FrameRateTest {

    @Test public void readsWhatIsTyped() {
        assertEquals(20, FrameRate.parse("0.2"));
        assertEquals(20, FrameRate.parse("0,2"));
        assertEquals(20, FrameRate.parse(" 0.2 fps "));
        assertEquals(1, FrameRate.parse("0.01"));
        assertEquals(25, FrameRate.parse("0.25"));
        assertEquals(2400, FrameRate.parse("24"));
        assertEquals(12000, FrameRate.parse("120"));
    }

    @Test public void wholeFromOneUp() {
        assertEquals(200, FrameRate.parse("1.5"));
        assertEquals(100, FrameRate.parse("1.4"));
    }

    @Test public void refusesTheRest() {
        assertEquals(-1, FrameRate.parse("0"));
        assertEquals(-1, FrameRate.parse("0.001"));
        assertEquals(-1, FrameRate.parse("121"));
        assertEquals(-1, FrameRate.parse("-1"));
        assertEquals(-1, FrameRate.parse(""));
        assertEquals(-1, FrameRate.parse("fast"));
        assertEquals(-1, FrameRate.parse(null));
        assertEquals(-1, FrameRate.parse("1e9"));
    }

    @Test public void timeBetweenFrames() {
        assertEquals(5000, FrameRate.frameMs(20));
        assertEquals(100_000, FrameRate.frameMs(1));
        assertEquals(2000, FrameRate.frameMs(50));
        assertEquals(20, FrameRate.centi(5000));
        assertEquals(33, FrameRate.centi(FrameRate.frameMs(33)));
    }

    @Test public void saysItInTheLanguage() {
        assertEquals("0.2", FrameRate.text(20, Locale.US));
        assertEquals("0,25", FrameRate.text(25, Locale.FRANCE));
        assertEquals("24", FrameRate.text(2400, Locale.US));
        assertEquals("5", FrameRate.seconds(5000, Locale.US));
        assertEquals("3,3", FrameRate.seconds(3333, Locale.GERMANY));
    }
}
