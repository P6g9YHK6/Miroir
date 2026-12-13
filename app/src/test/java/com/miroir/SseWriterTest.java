package com.miroir;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SseWriterTest {

    /** Remembers which thread wrote to it. */
    private static final class Recorder extends OutputStream {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final CountDownLatch flushed = new CountDownLatch(1);
        volatile String thread;
        @Override public void write(int b) { bytes.write(b); thread = Thread.currentThread().getName(); }
        @Override public void write(byte[] b, int off, int len) {
            bytes.write(b, off, len);
            thread = Thread.currentThread().getName();
        }
        @Override public void flush() { flushed.countDown(); }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void eventsAreWrittenOffTheCallingThread() throws Exception {
        MiroirService service = Robolectric.buildService(MiroirService.class).get();
        Field f = MiroirService.class.getDeclaredField("sseClients");
        f.setAccessible(true);
        Recorder viewer = new Recorder();
        ((List<OutputStream>) f.get(service)).add(viewer);

        // The main thread mustn't touch sockets: pausing crashed the app when it did
        Method push = MiroirService.class.getDeclaredMethod("pushSseEvent", String.class);
        push.setAccessible(true);
        push.invoke(service, "{\"type\":\"pause\",\"on\":true}");

        assertTrue(viewer.flushed.await(2, TimeUnit.SECONDS));
        assertEquals("SseWriter", viewer.thread);
        assertEquals("data:{\"type\":\"pause\",\"on\":true}\n\n", viewer.bytes.toString(StandardCharsets.UTF_8.name()));
    }
}
