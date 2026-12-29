package com.miroir.core;

import org.junit.Test;

import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** A new encoder taking over: viewers stay, and get the new header in line, before the new keyframe. */
public class FanOutHeaderTest {

    /** What a viewer was sent, one entry per write. */
    private static final class Got extends OutputStream {
        final List<String> writes = new ArrayList<>();

        @Override public synchronized void write(int b) { writes.add(String.valueOf(b)); }

        @Override public synchronized void write(byte[] b, int off, int len) {
            writes.add(new String(b, off, len, java.nio.charset.StandardCharsets.US_ASCII));
        }

        synchronized List<String> now() { return new ArrayList<>(writes); }
    }

    private static byte[] b(String s) { return s.getBytes(java.nio.charset.StandardCharsets.US_ASCII); }

    private static void until(java.util.function.BooleanSupplier ok) throws InterruptedException {
        for (long end = System.currentTimeMillis() + 3000; !ok.getAsBoolean(); Thread.sleep(5)) {
            if (System.currentTimeMillis() > end) throw new AssertionError("timed out");
        }
    }

    private interface Body { void run(FanOut fan, Got[] got, Thread[] viewers) throws Exception; }

    /** Viewers that began with {@code headers}, each following a new header or not. */
    private static void with(String[] headers, boolean[] follows, Body body) throws Exception {
        FanOut fan = new FanOut(30, null);
        int n = headers.length;
        Got[] got = new Got[n];
        Thread[] viewers = new Thread[n];
        try (ServerSocket server = new ServerSocket(0)) {
            Socket[] ends = new Socket[2 * n];
            for (int i = 0; i < n; i++) {
                ends[2 * i] = new Socket("127.0.0.1", server.getLocalPort());
                Socket served = server.accept();
                ends[2 * i + 1] = served;
                got[i] = new Got();
                Got g = got[i];
                byte[] h = b(headers[i]);
                boolean f = follows[i];
                viewers[i] = new Thread(() -> fan.serve(served, g, h, false, f));
                viewers[i].start();
            }
            until(() -> fan.size() == n);
            body.run(fan, got, viewers);
            fan.closeAll();
            for (Thread t : viewers) t.join(2000);
            for (Socket s : ends) s.close();
        }
    }

    @Test
    public void viewersInGetTheNewHeaderBeforeTheNewKeyframe() throws Exception {
        with(new String[]{"init1"}, new boolean[]{true}, (fan, got, v) -> {
            fan.publish(b("key1"), true);
            fan.publish(b("p1"), false);
            until(() -> got[0].now().size() == 3);
            fan.replaced();
            // Sound in the same stream goes on while the new encoder starts
            fan.publish(b("sound1"), false);
            fan.newHeader(b("init2"));
            fan.publish(b("sound2"), false);
            fan.publish(b("key2"), true);
            fan.publish(b("p2"), false);
            until(() -> got[0].now().size() == 8);
            assertEquals(Arrays.asList("init1", "key1", "p1", "sound1", "init2", "sound2", "key2", "p2"), got[0].now());
        });
    }

    @Test
    public void aViewerThatBeganWithTheNewHeaderDoesNotGetItTwice() throws Exception {
        with(new String[]{"init2"}, new boolean[]{true}, (fan, got, v) -> {
            fan.newHeader(b("init2"));
            fan.publish(b("key2"), true);
            until(() -> got[0].now().size() == 2);
            Thread.sleep(50);
            assertEquals(Arrays.asList("init2", "key2"), got[0].now());
        });
    }

    @Test
    public void aViewerThatBeganWithTheOldHeaderJustAfterTheChangeGetsTheNewOne() throws Exception {
        FanOut fan = new FanOut(30, null);
        fan.newHeader(b("init2"));
        Got got = new Got();
        try (ServerSocket server = new ServerSocket(0);
             Socket a = new Socket("127.0.0.1", server.getLocalPort());
             Socket served = server.accept()) {
            Thread t = new Thread(() -> fan.serve(served, got, b("init1"), false, true));
            t.start();
            until(() -> fan.size() == 1);
            fan.publish(b("key2"), true);
            until(() -> got.now().size() == 3);
            assertEquals(Arrays.asList("init1", "init2", "key2"), got.now());
            fan.closeAll();
            t.join(2000);
        }
    }

    @Test
    public void aViewerThatCantFollowIsHungUp() throws Exception {
        with(new String[]{"init1", "init1"}, new boolean[]{false, true}, (fan, got, v) -> {
            fan.replaced();
            v[0].join(2000);
            assertFalse("the TV's connection ended", v[0].isAlive());
            assertTrue(v[1].isAlive());
            assertEquals(1, fan.size());
        });
    }

    @Test
    public void aCutForgetsTheHeader() {
        FanOut fan = new FanOut(30, null);
        fan.newHeader(b("init2"));
        fan.closeAll();
        assertEquals(null, fan.header());
    }
}
