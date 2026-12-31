package com.miroir.hls;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class HlsRingTest {
    private static final long FRAME_US = 33_333;
    private static final byte[] INIT = {1}, INIT2 = {2};

    /** {@code seconds} of 30 fps frames from {@code fromUs}, a keyframe every {@code gopS} seconds. */
    private static long frames(HlsRing r, long fromUs, double seconds, double gopS) {
        int n = (int) Math.round(seconds * 30), gop = (int) Math.round(gopS * 30);
        for (int i = 0; i < n; i++) r.video(new byte[]{(byte) i}, fromUs + i * FRAME_US, FRAME_US, i % gop == 0);
        return fromUs + n * FRAME_US;
    }

    private static List<String> lines(String playlist, String prefix) {
        List<String> out = new ArrayList<>();
        for (String l : playlist.split("\n")) if (l.startsWith(prefix)) out.add(l);
        return out;
    }

    @Test
    public void segmentsStartAtKeyframes() {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        // Frames before the first keyframe go nowhere
        r.video(new byte[]{9}, 0, FRAME_US, false);
        frames(r, FRAME_US, 6, 2);
        // The third segment is still open: its end isn't known before the next keyframe
        assertEquals(2, r.segments());
        HlsRing.Segment s = r.segment(0);
        assertEquals(60, s.data.length);
        assertEquals(0, s.data[0]);
        assertEquals(2_000_000, s.durationUs, FRAME_US);
        assertArrayEquals(INIT, r.init(0));
    }

    @Test
    public void anEarlyKeyframeStaysInItsSegment() {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        r.video(new byte[1], 0, FRAME_US, true);
        r.video(new byte[1], 500_000, FRAME_US, true);
        r.video(new byte[1], 1_200_000, FRAME_US, true);
        r.video(new byte[1], 2_500_000, FRAME_US, true);
        assertEquals(1, r.segments());
        assertEquals(3, r.segment(0).data.length);
    }

    @Test
    public void aLateKeyframeIsAskedForOnce() {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        boolean asked = false;
        int asks = 0;
        for (int i = 0; i < 100; i++) {
            if (r.video(new byte[1], i * FRAME_US, FRAME_US, i == 0)) {
                asks++;
                if (!asked) assertTrue(i * FRAME_US >= HlsRing.ASK_KEY_US - FRAME_US);
                asked = true;
            }
        }
        assertEquals(1, asks);
    }

    /** On a still screen frames come seconds apart: a keyframe's arrival ends the segment, not its passing on. */
    @Test
    public void aKeyframeArrivingEndsTheSegment() {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        r.video(new byte[]{1}, 0, 2_000_000, true);
        r.video(new byte[]{2}, 2_000_000, 2_000_000, false);
        assertEquals(0, r.segments());
        r.keyArrived();
        assertEquals(1, r.segments());
        // The keyframe, passed on later, starts the next one
        r.video(new byte[]{3}, 4_000_000, 2_000_000, true);
        assertEquals(1, r.segments());
    }

    /** A still screen: the first segment ends once frames stop, without waiting for a keyframe. */
    @Test
    public void aStillScreenEndsTheFirstSegment() throws InterruptedException {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        r.video(new byte[]{1}, 0, 600_000, true);
        r.video(new byte[]{2}, 600_000, 600_000, false);
        long start = System.nanoTime();
        assertTrue(r.await(5000));
        long tookMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(1, r.segments());
        assertTrue("took " + tookMs + " ms", tookMs < 2000);
    }

    /** Under a second in: still no segment, as a player would skip so short a start. */
    @Test
    public void aShortStartWaits() throws InterruptedException {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        r.video(new byte[]{1}, 0, 300_000, true);
        assertFalse(r.await(1500));
        assertEquals(0, r.segments());
    }

    @Test
    public void playlistFollowsRfc8216() {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        frames(r, 0, 11, 2);
        String p = r.playlist("pin=1234");
        assertTrue(p.startsWith("#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-TARGETDURATION:2\n"));
        // Listed: the fewest newest segments that make three target durations (each just under 2 s)
        List<String> inf = lines(p, "#EXTINF:");
        assertEquals(4, inf.size());
        for (String l : inf) assertEquals("#EXTINF:2.000,", l);
        assertEquals("#EXT-X-MEDIA-SEQUENCE:1", lines(p, "#EXT-X-MEDIA-SEQUENCE").get(0));
        assertEquals(Arrays.asList("live.m4s?n=1&pin=1234", "live.m4s?n=2&pin=1234", "live.m4s?n=3&pin=1234",
            "live.m4s?n=4&pin=1234"), lines(p, "live.m4s"));
        assertEquals(Arrays.asList("#EXT-X-MAP:URI=\"live-init.mp4?run=0&pin=1234\""), lines(p, "#EXT-X-MAP"));
        assertFalse(Arrays.asList(p.split("\n")).contains("#EXT-X-DISCONTINUITY"));
        // Rounded, no segment is longer than the target
        for (int n = 0; n < r.segments(); n++) assertTrue(Math.round(r.segment(n).durationUs / 1e6) <= HlsRing.TARGET_S);
    }

    @Test
    public void aNewRunIsADiscontinuityWithItsOwnInit() {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        long t = frames(r, 0, 4.1, 2);
        // The encoder changed: the open segment ends here, the next starts a run
        r.restart(INIT2);
        frames(r, t + 5_000_000, 2.1, 2);
        String p = r.playlist("");
        assertEquals("#EXT-X-DISCONTINUITY-SEQUENCE:0", lines(p, "#EXT-X-DISCONTINUITY-SEQUENCE").get(0));
        String[] l = p.split("\n");
        List<String> body = Arrays.asList(l).subList(Arrays.asList(l).indexOf("#EXT-X-INDEPENDENT-SEGMENTS") + 1, l.length);
        assertEquals(Arrays.asList(
            "#EXT-X-MAP:URI=\"live-init.mp4?run=0\"", "#EXTINF:2.000,", "live.m4s?n=0",
            "#EXTINF:2.000,", "live.m4s?n=1",
            "#EXTINF:0.100,", "live.m4s?n=2",
            "#EXT-X-DISCONTINUITY", "#EXT-X-MAP:URI=\"live-init.mp4?run=1\"", "#EXTINF:2.000,", "live.m4s?n=3"), body);
        assertArrayEquals(INIT2, r.init(1));
    }

    @Test
    public void breaksThatLeftThePlaylistAreCounted() {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        long t = frames(r, 0, 2.1, 2);
        r.restart(INIT);
        t = frames(r, t, 2.1, 2);
        r.restart(INIT);
        frames(r, t, 12.1, 2);
        String p = r.playlist("");
        assertEquals("#EXT-X-DISCONTINUITY-SEQUENCE:2", lines(p, "#EXT-X-DISCONTINUITY-SEQUENCE").get(0));
        assertFalse(Arrays.asList(p.split("\n")).contains("#EXT-X-DISCONTINUITY"));
    }

    @Test
    public void onlyAFewSegmentsAreKept() {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        frames(r, 0, 120, 2);
        long held = 0;
        int first = -1;
        for (int n = 0; n < 60; n++) {
            HlsRing.Segment s = r.segment(n);
            if (s == null) continue;
            if (first < 0) first = n;
            held += s.durationUs;
        }
        // Less than one segment past what is held
        assertTrue(held < HlsRing.HELD_US + 2_500_000);
        // Past the playlist's three target durations, some stay for players still reading an older one
        assertTrue(held > HlsRing.LISTED_US + HlsRing.TARGET_S * 1_000_000L);
        assertNull(r.segment(first - 1));
        assertNotNull(r.segment(58));
    }

    @Test
    public void clearedItForgetsAndStartsARun() {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        long t = frames(r, 0, 4.1, 2);
        r.clear();
        assertEquals(0, r.segments());
        r.sound(new byte[5]);
        frames(r, t, 2.1, 2);
        assertEquals(1, r.segments());
        assertEquals(1, r.segment(2).run);
        assertNull(r.init(0));
        assertFalse(Arrays.asList(r.playlist("").split("\n")).contains("#EXT-X-DISCONTINUITY"));
    }

    @Test
    public void soundGoesInTheOpenSegment() {
        HlsRing r = new HlsRing();
        r.restart(INIT);
        r.sound(new byte[7]);
        r.video(new byte[1], 0, 2_000_000, true);
        r.sound(new byte[7]);
        r.video(new byte[1], 2_000_000, FRAME_US, true);
        assertEquals(8, r.segment(0).data.length);
    }

    @Test
    public void addressesKeepOnlyWhatIsSafe() {
        assertEquals("pin=12%2034&from=page", HlsFormat.kept("t=99&pin=12%2034&n=4&from=page&run=1"));
        assertEquals("", HlsFormat.kept("x=\"a\"&y=<b>"));
        assertEquals(17, HlsFormat.number("pin=1&n=17", "n"));
        assertEquals(-1, HlsFormat.number("pin=1", "n"));
        assertEquals(-1, HlsFormat.number("n=x", "n"));
    }
}
