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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SseWriterTest {

    /** Remembers whether anyone wrote to it, and whether it was closed. */
    private static final class Recorder extends OutputStream {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final CountDownLatch closed = new CountDownLatch(1);
        @Override public void write(int b) { bytes.write(b); }
        @Override public void write(byte[] b, int off, int len) { bytes.write(b, off, len); }
        @Override public void close() { closed.countDown(); }
    }

    @SuppressWarnings("unchecked")
    private static List<MiroirService.SseClient> clients(MiroirService service) throws Exception {
        Field f = MiroirService.class.getDeclaredField("sseClients");
        f.setAccessible(true);
        return (List<MiroirService.SseClient>) f.get(service);
    }

    private static void push(MiroirService service, String json) throws Exception {
        Method push = MiroirService.class.getDeclaredMethod("pushSseEvent", String.class);
        push.setAccessible(true);
        push.invoke(service, json);
    }

    /** The main thread mustn't touch sockets: pausing crashed the app when it did. */
    @Test
    public void eventsAreQueuedNotWrittenByTheCaller() throws Exception {
        MiroirService service = Robolectric.buildService(MiroirService.class).get();
        Recorder viewer = new Recorder();
        MiroirService.SseClient client = new MiroirService.SseClient(viewer);
        clients(service).add(client);

        push(service, "{\"type\":\"pause\",\"on\":true}");

        assertEquals(0, viewer.bytes.size());
        assertEquals("data:{\"type\":\"pause\",\"on\":true}\n\n",
            new String(client.queue.poll(), StandardCharsets.UTF_8));
    }

    /** One viewer not reading anymore holds up nobody: it's let go, the others keep their news. */
    @Test
    public void aViewerThatStopsReadingIsLetGo() throws Exception {
        MiroirService service = Robolectric.buildService(MiroirService.class).get();
        Recorder stuck = new Recorder(), fine = new Recorder();
        MiroirService.SseClient stuckClient = new MiroirService.SseClient(stuck);
        MiroirService.SseClient fineClient = new MiroirService.SseClient(fine);
        clients(service).add(stuckClient);
        clients(service).add(fineClient);

        for (int i = 0; i < 64; i++) {
            push(service, "{\"n\":" + i + "}");
            fineClient.queue.poll();
        }
        push(service, "{\"n\":64}");

        assertTrue(stuck.closed.await(2, TimeUnit.SECONDS));
        assertFalse(clients(service).contains(stuckClient));
        assertTrue(clients(service).contains(fineClient));
        assertEquals("data:{\"n\":64}\n\n", new String(fineClient.queue.poll(), StandardCharsets.UTF_8));
    }
}
