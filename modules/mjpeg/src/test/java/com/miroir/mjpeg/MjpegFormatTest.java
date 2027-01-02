package com.miroir.mjpeg;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MjpegFormatTest {

    /** Only an exact from=page parameter marks the viewer page, wherever it is in the query. */
    @Test
    public void viewerPageIsToldByItsQuery() {
        assertTrue(MjpegFormat.fromPage("from=page"));
        assertTrue(MjpegFormat.fromPage("t=1&from=page&x=2"));
        assertFalse(MjpegFormat.fromPage(null));
        assertFalse(MjpegFormat.fromPage(""));
        assertFalse(MjpegFormat.fromPage("from=pages"));
        assertFalse(MjpegFormat.fromPage("xfrom=page"));
    }

    /** It carries JPEGs, on the stream and the snapshot, and reports its pace. */
    @Test
    public void servesJpegOnItsTwoPaths() {
        MjpegFormat f = new MjpegFormat();
        assertEquals(List.of("jpeg"), f.carries());
        assertEquals(List.of("/stream", "/snapshot.jpg"), f.paths());
        assertTrue(f.reportsPace());
        assertEquals(0, f.viewers());
    }
}
