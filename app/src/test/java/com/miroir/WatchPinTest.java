package com.miroir;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WatchPinTest {

    private static final String FULL = "111111", WATCH = "222222";
    private MiroirService service;

    @Before
    public void setUp() {
        MiroirService.setHttpsEnabled(false);
        MiroirService.setAuthMode(MiroirService.AuthMode.PIN);
        MiroirService.setRequiredPin(FULL);
        MiroirService.setWatchPin(WATCH);
        service = Robolectric.buildService(MiroirService.class).get();
    }

    @After
    public void tearDown() throws Exception {
        Method m = MiroirService.class.getDeclaredMethod("stopCapture");
        m.setAccessible(true);
        m.invoke(service);
        MiroirService.setAuthMode(MiroirService.AuthMode.NONE);
        MiroirService.setWatchPin("");
    }

    @Test
    public void eachPinGetsItsOwnAccess() {
        HashMap<String, String> none = new HashMap<>();
        assertEquals(MiroirService.Access.FULL, service.access("pin=" + FULL, none));
        assertEquals(MiroirService.Access.WATCH, service.access("pin=" + WATCH, none));
        assertEquals(MiroirService.Access.NONE, service.access("pin=333333", none));
        MiroirService.setWatchPin("");
        assertEquals(MiroirService.Access.NONE, service.access("pin=" + WATCH, none));
    }

    @Test
    public void watchOnlyPinSeesButDoesNotHear() throws Exception {
        int port = startServer();
        assertTrue(get(port, "/audio?pin=" + WATCH).startsWith("HTTP/1.1 403"));
        assertTrue(get(port, "/audio.webm?pin=" + WATCH).startsWith("HTTP/1.1 403"));
        // The video is let through
        assertTrue(get(port, "/stream?pin=" + WATCH).startsWith("HTTP/1.1 200"));

        String page = get(port, "/?pin=" + WATCH);
        assertTrue(page.contains("var PIN='" + WATCH + "';"));
        assertTrue(page.contains("var CAN_HEAR=false;"));
        // The full PIN must never reach a watch-only viewer
        assertFalse(page.contains(FULL));
    }

    @Test
    public void fullPinStillHearsEverything() throws Exception {
        int port = startServer();
        String page = get(port, "/?pin=" + FULL);
        assertTrue(page.contains("var PIN='" + FULL + "';"));
        assertTrue(page.contains("var CAN_HEAR=true;"));
        assertFalse(page.contains(WATCH));
        assertFalse(get(port, "/audio?pin=" + FULL).startsWith("HTTP/1.1 403"));
    }

    private int startServer() throws Exception {
        Field running = MiroirService.class.getDeclaredField("running");
        running.setAccessible(true);
        running.set(service, true);
        Method start = MiroirService.class.getDeclaredMethod("startHttpServer", int.class);
        start.setAccessible(true);
        start.invoke(service, 0);
        Field f = MiroirService.class.getDeclaredField("serverSocket");
        f.setAccessible(true);
        long deadline = System.currentTimeMillis() + 2000;
        while (System.currentTimeMillis() < deadline) {
            ServerSocket ss = (ServerSocket) f.get(service);
            if (ss != null && ss.getLocalPort() > 0) return ss.getLocalPort();
            Thread.sleep(10);
        }
        throw new AssertionError("server did not start");
    }

    private static String get(int port, String path) throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(3000);
            OutputStream out = s.getOutputStream();
            out.write(("GET " + path + " HTTP/1.1\r\nHost: x\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            try {
                while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
            } catch (java.net.SocketTimeoutException ignored) {
                // long-lived responses: what arrived is enough
            }
            return buf.toString("UTF-8");
        }
    }
}
