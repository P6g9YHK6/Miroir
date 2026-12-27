package com.miroir.browsers;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BrowsersTargetTest {

    /** Remembers whether anyone wrote to it, and whether it was closed. */
    private static final class Recorder extends OutputStream {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final CountDownLatch closed = new CountDownLatch(1);
        @Override public void write(int b) { bytes.write(b); }
        @Override public void write(byte[] b, int off, int len) { bytes.write(b, off, len); }
        @Override public void close() { closed.countDown(); }
    }

    /** The main thread mustn't touch sockets: pausing crashed the app when it did. */
    @Test
    public void eventsAreQueuedNotWrittenByTheCaller() {
        BrowsersTarget b = new BrowsersTarget(0, null);
        Recorder viewer = new Recorder();
        BrowsersTarget.Page page = new BrowsersTarget.Page(viewer);
        b.pages.add(page);

        b.push("{\"type\":\"pause\",\"on\":true}");

        assertEquals(0, viewer.bytes.size());
        assertEquals("data:{\"type\":\"pause\",\"on\":true}\n\n", new String(page.queue.poll(), StandardCharsets.UTF_8));
    }

    /** One page not reading anymore holds up nobody: it's let go, the others keep their news. */
    @Test
    public void aPageThatStopsReadingIsLetGo() throws Exception {
        BrowsersTarget b = new BrowsersTarget(0, null);
        Recorder stuck = new Recorder(), fine = new Recorder();
        BrowsersTarget.Page stuckPage = new BrowsersTarget.Page(stuck), finePage = new BrowsersTarget.Page(fine);
        b.pages.add(stuckPage);
        b.pages.add(finePage);

        for (int i = 0; i < 64; i++) {
            b.push("{\"n\":" + i + "}");
            finePage.queue.poll();
        }
        b.push("{\"n\":64}");

        assertTrue(stuck.closed.await(2, TimeUnit.SECONDS));
        assertFalse(b.pages.contains(stuckPage));
        assertTrue(b.pages.contains(finePage));
        assertEquals(1, b.dropped());
        assertEquals("data:{\"n\":64}\n\n", new String(finePage.queue.poll(), StandardCharsets.UTF_8));
    }
}
