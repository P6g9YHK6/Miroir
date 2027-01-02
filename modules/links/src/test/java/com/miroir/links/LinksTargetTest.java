package com.miroir.links;

import com.miroir.core.Part;

import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LinksTargetTest {
    private final LinksTarget links = new LinksTarget();

    /** Every format it says it plays has its address among the links, HLS with all its parts. */
    @Test
    public void everyFormatPlayedHasItsLink() {
        Map<String, List<String>> plays = links.plays();
        assertEquals(List.of("mjpeg", "mp4", "wav", "hls"), List.copyOf(plays.keySet()));
        for (String path : new String[]{"/stream", "/snapshot.jpg", "/live.mp4", "/audio", "/live.m3u8", "/live-init.mp4", "/live.m4s"}) {
            assertTrue(path, links.links().contains(path));
        }
        assertFalse(links.links().contains("/"));
        assertEquals(List.of("h264", "aac"), plays.get("hls"));
    }

    /** It needs nothing in particular, and names at least one player it was tested with. */
    @Test
    public void needsNothingAndWasTested() {
        assertTrue(links.needs().isEmpty());
        boolean tested = false;
        for (Part.Use u : links.worksWith()) tested |= u.tested;
        assertTrue(tested);
    }
}
