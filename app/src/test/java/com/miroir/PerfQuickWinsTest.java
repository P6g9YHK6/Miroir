package com.miroir;

import com.miroir.core.ErrorReporter;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** What Phase 1 of the optimisation changed, so it stays that way. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PerfQuickWinsTest {

    /** A closed screen used to stay in the error reporter's listeners, and with it all its views. */
    @Test public void closedScreensLeaveNoListenerBehind() {
        int before = ErrorReporter.get().listenerCount();
        for (int i = 0; i < 3; i++) {
            ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).create().start().resume();
            assertEquals(before + 1, ErrorReporter.get().listenerCount());
            c.pause().stop().destroy();
        }
        assertEquals(before, ErrorReporter.get().listenerCount());
    }

    @Test public void cameraRunsNoFasterThanTheStream() {
        int[][] ranges = {{15, 15}, {7, 30}, {30, 30}, {15, 30}, {60, 60}};
        assertArrayEquals(new int[]{15, 15}, CameraFeed.fpsRange(ranges, 10));
        // The lowest floor among the slowest that reach it: longer exposures in the dark
        assertArrayEquals(new int[]{7, 30}, CameraFeed.fpsRange(ranges, 24));
        assertArrayEquals(new int[]{60, 60}, CameraFeed.fpsRange(ranges, 45));
        assertNull(CameraFeed.fpsRange(ranges, 120));
    }

    @Test public void pageGzipsBackToTheSameBytes() throws Exception {
        StringBuilder page = new StringBuilder();
        for (int i = 0; i < 2000; i++) page.append("<div class=\"row\">Miroir ").append(i % 7).append("</div>\n");
        byte[] raw = page.toString().getBytes(StandardCharsets.UTF_8);
        byte[] zipped = MiroirService.gzip(raw);
        assertTrue(zipped.length < raw.length / 5);
        ByteArrayOutputStream back = new ByteArrayOutputStream();
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(zipped))) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) back.write(buf, 0, n);
        }
        assertArrayEquals(raw, back.toByteArray());
    }
}
