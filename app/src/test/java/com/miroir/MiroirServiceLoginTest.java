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
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The PIN page and the block after too many wrong tries, through the real HTTP server. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MiroirServiceLoginTest {

    private MiroirService service;
    private int port;

    @Before
    public void setUp() throws Exception {
        MiroirService.setHttpsEnabled(false);
        MiroirService.setAuthMode(MiroirService.AuthMode.PIN);
        MiroirService.setRequiredPin("123456");
        service = Robolectric.buildService(MiroirService.class).get();
        service.installModules();
        Field running = MiroirService.class.getDeclaredField("running");
        running.setAccessible(true);
        running.set(service, true);
        Method start = MiroirService.class.getDeclaredMethod("startHttpServer", int.class);
        start.setAccessible(true);
        start.invoke(service, 0);
        Field f = MiroirService.class.getDeclaredField("serverSocket");
        f.setAccessible(true);
        for (int i = 0; i < 200 && port == 0; i++) {
            ServerSocket ss = (ServerSocket) f.get(service);
            if (ss != null) port = ss.getLocalPort();
            Thread.sleep(10);
        }
    }

    @After
    public void tearDown() throws Exception {
        Method stop = MiroirService.class.getDeclaredMethod("stopCapture");
        stop.setAccessible(true);
        stop.invoke(service);
        MiroirService.setAuthMode(MiroirService.AuthMode.NONE);
    }

    /** Off by default, and behind the PIN like everything else. */
    @Test
    public void controlIsRefusedWithoutPinOrRights() throws Exception {
        String r = get("/control");
        assertTrue(r, r.startsWith("HTTP/1.1 403 "));
        assertFalse(r.contains("name=\"pin\""));
        r = get("/control?pin=123456");
        assertTrue(r, r.startsWith("HTTP/1.1 400 "));
        r = get("/control?pin=123456", "Origin: http://x", "Upgrade: websocket", "Sec-WebSocket-Version: 13",
            "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==");
        assertTrue(r, r.startsWith("HTTP/1.1 403 "));
    }

    /** The headset view's code holds nothing private: it loads before the PIN, and only once per version. */
    @Test
    public void headsetScriptNeedsNoPin() throws Exception {
        String r = get("/vr.js", "Accept-Encoding: gzip");
        assertTrue(r, r.startsWith("HTTP/1.1 200 "));
        assertTrue(r.contains("Content-Type: text/javascript"));
        assertTrue(r.contains("Content-Encoding: gzip"));
        assertFalse("the PIN must not leak", r.contains("123456"));
        String tag = r.split("ETag: ")[1].split("\r\n")[0];
        r = get("/vr.js", "Accept-Encoding: gzip", "If-None-Match: " + tag);
        assertTrue(r, r.startsWith("HTTP/1.1 304 "));
        // Its name only: anything else still asks for the PIN
        assertTrue(get("/vr.jsx").startsWith("HTTP/1.1 403 "));
    }

    @Test
    public void pageWithoutPinAsksForIt() throws Exception {
        String r = get("/");
        assertTrue(r, r.startsWith("HTTP/1.1 403 "));
        assertTrue(r.contains("Cache-Control: no-store"));
        assertTrue(r.contains("name=\"pin\""));
        assertFalse(r.contains("Wrong PIN"));
        assertFalse(r.contains("{{"));
        assertFalse("the PIN must not leak into the page", r.contains("123456"));
    }

    @Test
    public void wrongPinSaysSoInTheChosenLanguage() throws Exception {
        assertTrue(get("/?pin=000000").contains("Wrong PIN"));
        String fr = get("/?pin=000000&lang=fr");
        assertTrue(fr.contains("<html lang=\"fr\">"));
        assertTrue(fr.contains("Code PIN incorrect"));
        assertTrue(fr.contains("name=\"lang\" value=\"fr\""));
        assertFalse(get("/?lang=%22%3E%3Cscript%3E").contains("name=\"lang\""));
    }

    @Test
    public void streamPathsStayPlainErrors() throws Exception {
        for (String path : new String[]{"/stream", "/events", "/ping", "/video.mp4", "/audio"}) {
            String r = get(path);
            assertTrue(path, r.startsWith("HTTP/1.1 403 "));
            assertFalse(path, r.contains("<form"));
        }
    }

    /** The page's ping every 2 seconds reuses one connection instead of opening a new one each time. */
    @Test
    public void pingsShareOneConnection() throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            InputStream in = s.getInputStream();
            for (int i = 0; i < 3; i++) {
                s.getOutputStream().write("GET /ping?pin=123456 HTTP/1.1\r\nHost: x\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                String head = MiroirService.readRequestHead(in);
                assertTrue(head, head.startsWith("HTTP/1.1 204 "));
                assertTrue(head, head.contains("Connection: keep-alive"));
            }
        }
    }

    @Test
    public void tenWrongPinsBlockEvenTheRightOne() throws Exception {
        assertTrue(get("/?pin=123456").startsWith("HTTP/1.1 200 "));
        for (int i = 0; i < 9; i++) assertTrue(get("/ping?pin=00000" + i).startsWith("HTTP/1.1 403 "));
        assertTrue(get("/ping?pin=123456").startsWith("HTTP/1.1 204 "));
        String tenth = get("/ping?pin=000009");
        assertTrue(tenth, tenth.startsWith("HTTP/1.1 429 "));
        assertTrue(tenth.contains("Retry-After: 300"));
        String page = get("/?pin=123456");
        assertTrue(page, page.startsWith("HTTP/1.1 429 "));
        assertTrue(page.contains("Try again in 5 min."));
        assertTrue(page.contains("disabled"));
        assertTrue(get("/ping?pin=123456").startsWith("HTTP/1.1 429 "));
    }

    @Test
    public void basicAuthIsLimitedToo() throws Exception {
        MiroirService.setAuthMode(MiroirService.AuthMode.BASIC);
        MiroirService.setBasicCredentials("viewer", "s3cret");
        assertTrue(get("/").startsWith("HTTP/1.1 401 "));
        for (int i = 0; i < 9; i++) assertTrue(get("/", "Authorization: Basic AAA" + i).startsWith("HTTP/1.1 401 "));
        assertTrue(get("/", "Authorization: Basic AAA9").startsWith("HTTP/1.1 429 "));
    }

    private String get(String target, String... headers) throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            StringBuilder req = new StringBuilder("GET " + target + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\n");
            for (String h : headers) req.append(h).append("\r\n");
            s.getOutputStream().write(req.append("\r\n").toString().getBytes(StandardCharsets.UTF_8));
            InputStream in = s.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }
}
