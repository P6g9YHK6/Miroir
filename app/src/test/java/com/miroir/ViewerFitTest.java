package com.miroir;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ViewerFitTest {
    private final ViewerFit f = new ViewerFit();

    @Test public void noStreamsNeedsTheSetting() {
        assertEquals(80, f.percent(80, 0));
    }

    @Test public void aPageDrawingItSmallShrinksOnlyAfterItHeldStill() {
        f.opened("s1", "a");
        f.need("a", 100, 0.45, 0);
        assertEquals(100, f.percent(100, 0));
        assertEquals(100, f.percent(100, ViewerFit.SHRINK_MS - 1));
        f.need("a", 100, 0.45, ViewerFit.SHRINK_MS);
        assertEquals(45, f.percent(100, ViewerFit.SHRINK_MS));
    }

    @Test public void growsAtOnce() {
        f.opened("s1", "a");
        f.need("a", 100, 0.45, 0);
        f.percent(100, 0);
        f.need("a", 100, 0.45, 6000);
        assertEquals(45, f.percent(100, 6000));
        f.need("a", 45, 2, 6100);
        assertEquals(90, f.percent(100, 6100));
    }

    @Test public void aStreamThatDoesntSayNeedsAll() {
        f.opened("s1", "a");
        f.opened("vlc", null);
        f.need("a", 100, 0.3, 0);
        f.percent(100, 0);
        assertEquals(100, f.percent(100, 10_000));
        f.closed("vlc");
        f.need("a", 100, 0.3, 10_000);
        f.percent(100, 10_000);
        f.need("a", 100, 0.3, 16_000);
        assertEquals(30, f.percent(100, 16_000));
    }

    @Test public void aQuietPageNeedsAll() {
        f.opened("s1", "a");
        f.need("a", 100, 0.5, 0);
        f.percent(100, 0);
        assertEquals(50, f.percent(100, ViewerFit.SHRINK_MS));
        assertEquals(100, f.percent(100, ViewerFit.FRESH_MS + 1));
    }

    @Test public void neverAboveTheSettingNorBelowTheFloor() {
        f.opened("s1", "a");
        f.need("a", 100, 0.01, 0);
        f.percent(70, 0);
        assertEquals(ViewerFit.FLOOR, f.percent(70, ViewerFit.SHRINK_MS));
        f.need("a", 100, 3, ViewerFit.SHRINK_MS);
        assertEquals(70, f.percent(70, ViewerFit.SHRINK_MS));
    }

    @Test public void aFrameDrawnAtItsOwnSizeHoldsStill() {
        f.opened("s1", "a");
        f.need("a", 45, 1.01, 0);
        f.percent(100, 0);
        assertEquals(45, f.percent(100, ViewerFit.SHRINK_MS));
    }

    @Test public void savingAsksForAll() {
        f.opened("s1", "a");
        f.need("a", 100, 0.5, 0);
        f.percent(100, 0);
        f.percent(100, ViewerFit.SHRINK_MS);
        f.full("a", ViewerFit.SHRINK_MS + 1);
        assertEquals(100, f.percent(100, ViewerFit.SHRINK_MS + 1));
    }

    @Test public void oddNamesAreIgnored() {
        f.opened("s1", "a/b");
        f.need("a/b", 100, 0.5, 0);
        f.percent(100, 0);
        assertEquals(100, f.percent(100, ViewerFit.SHRINK_MS));
    }
}
