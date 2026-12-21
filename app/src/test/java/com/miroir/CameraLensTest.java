package com.miroir;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/** How lenses are named, kept and found again. */
public class CameraLensTest {

    private static CameraFeed.Lens lens(String id, String physical, boolean front, float zoom) {
        CameraFeed.Lens l = new CameraFeed.Lens(id, physical, front, 12, 1.8f, .1f);
        l.zoom = zoom;
        return l;
    }

    @Test
    public void namesFollowTheFieldOfView() {
        assertEquals(R.string.lens_ultra_wide, lens("0", "2", false, .5f).nameRes());
        assertEquals(R.string.lens_main, lens("0", null, false, 1).nameRes());
        assertEquals(R.string.lens_tele, lens("0", "3", false, 3).nameRes());
        // A wider selfie lens is just wide
        assertEquals(R.string.lens_wide, lens("1", "4", true, .7f).nameRes());
    }

    @Test
    public void zoomLabelsReadLikeACameraApp() {
        assertEquals(".5×", lens("0", "2", false, .5f).zoomLabel());
        assertEquals("1×", lens("0", null, false, 1.02f).zoomLabel());
        assertEquals("3×", lens("0", "3", false, 3).zoomLabel());
        assertEquals("2.5×", lens("0", "3", false, 2.5f).zoomLabel());
    }

    @Test
    public void keyTellsAPhysicalLensFromItsCamera() {
        assertEquals("0", lens("0", null, false, 1).key());
        assertEquals("0/2", lens("0", "2", false, .5f).key());
    }

    @Test
    public void findsTheKeptLensElseTheSidesFirst() {
        CameraFeed.Lens main = lens("0", null, false, 1), ultra = lens("0", "2", false, .5f), selfie = lens("1", null, true, 1);
        List<CameraFeed.Lens> all = Arrays.asList(main, ultra, selfie);
        assertSame(ultra, CameraFeed.find(all, "0/2", false));
        assertSame(main, CameraFeed.find(all, "gone", false));
        assertSame(selfie, CameraFeed.find(all, "", true));
        // No front camera at all: the back one rather than nothing
        assertSame(main, CameraFeed.find(Arrays.asList(main, ultra), "", true));
        assertNull(CameraFeed.find(Arrays.<CameraFeed.Lens>asList(), "", false));
    }
}
