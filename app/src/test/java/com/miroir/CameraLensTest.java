package com.miroir;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/** How lenses are named, kept and found again. */
public class CameraLensTest {

    private static com.miroir.core.Camera.Lens lens(String id, String physical, boolean front, float zoom) {
        com.miroir.core.Camera.Lens l = new com.miroir.core.Camera.Lens(id, physical, front, 12, 1.8f, .1f);
        l.zoom = zoom;
        return l;
    }

    @Test
    public void namesFollowTheFieldOfView() {
        assertEquals(R.string.lens_ultra_wide, CameraSource.nameRes(lens("0", "2", false, .5f)));
        assertEquals(R.string.lens_main, CameraSource.nameRes(lens("0", null, false, 1)));
        assertEquals(R.string.lens_tele, CameraSource.nameRes(lens("0", "3", false, 3)));
        // A wider selfie lens is just wide
        assertEquals(R.string.lens_wide, CameraSource.nameRes(lens("1", "4", true, .7f)));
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
        com.miroir.core.Camera.Lens main = lens("0", null, false, 1), ultra = lens("0", "2", false, .5f), selfie = lens("1", null, true, 1);
        List<com.miroir.core.Camera.Lens> all = Arrays.asList(main, ultra, selfie);
        assertSame(ultra, com.miroir.core.Camera.find(all, "0/2", false));
        assertSame(main, com.miroir.core.Camera.find(all, "gone", false));
        assertSame(selfie, com.miroir.core.Camera.find(all, "", true));
        // No front camera at all: the back one rather than nothing
        assertSame(main, com.miroir.core.Camera.find(Arrays.asList(main, ultra), "", true));
        assertNull(com.miroir.core.Camera.find(Arrays.<com.miroir.core.Camera.Lens>asList(), "", false));
    }
}
