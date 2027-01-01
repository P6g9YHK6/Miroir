package com.miroir;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MiroirServiceStreamingTest {

    private MiroirService service;

    @After
    public void tearDown() throws Exception {
        if (service != null) {
            Method m = MiroirService.class.getDeclaredMethod("stopCapture");
            m.setAccessible(true);
            m.invoke(service);
        }
        MiroirService.setAuthMode(MiroirService.AuthMode.NONE);
    }

    @Test
    public void capSizeFitsLongEdgeToMaxWidth() {
        assertArrayEquals(new int[]{1280, 576}, MiroirService.computeCapSize(2400, 1080, 1280, 720));
        assertArrayEquals(new int[]{576, 1280}, MiroirService.computeCapSize(1080, 2400, 1280, 720));
    }

    @Test
    public void capSizeAlsoFitsShortEdgeToMaxHeight() {
        // 4:3 at 1280 wide is 960 tall, over the 720 cap, so it's scaled down again
        assertArrayEquals(new int[]{960, 720}, MiroirService.computeCapSize(1600, 1200, 1280, 720));
    }

    /** The heartbeat carries what the page's Diagnostics draw, and the phone's own state only when shared. */
    @Test
    public void heartbeatSharesThePhoneOnlyWhenAllowed() throws Exception {
        service = org.robolectric.Robolectric.buildService(MiroirService.class).create().get();
        Field share = MiroirService.class.getDeclaredField("shareDiagnostics");
        share.setAccessible(true);
        Method ping = MiroirService.class.getDeclaredMethod("pingJson", float.class, long.class, long.class, Socket.class, String.class);
        ping.setAccessible(true);
        try {
            share.set(null, false);
            org.json.JSONObject plain = new org.json.JSONObject((String) ping.invoke(service, 24f, 4200L, 17000L, null, "192.168.1.20"));
            assertEquals("ping", plain.getString("type"));
            assertEquals(4200, plain.getInt("kbps"));
            assertEquals(17000, plain.getInt("frameBytes"));
            assertTrue(plain.has("target") && plain.has("quality") && plain.has("percent") && plain.has("locks"));
            assertFalse("the phone's state went out without being shared", plain.has("phone"));
            assertFalse("who watches went out without being shared", plain.has("watching"));

            share.set(null, true);
            java.util.Map<String, String> headers = new java.util.HashMap<>();
            headers.put("user-agent", "curl/8.5.0");
            headers.put("x-forwarded-for", "192.168.1.20, 10.0.0.1");
            int id = Viewers.add("10.0.0.2", headers, Viewers.MJPEG);
            org.json.JSONObject shared = new org.json.JSONObject((String) ping.invoke(service, 24f, 0L, 0L, null, "192.168.1.20"));
            Viewers.remove(id);
            assertTrue(shared.has("phone"));
            org.json.JSONObject viewer = shared.getJSONArray("watching").getJSONObject(0);
            assertEquals("curl", viewer.getString("device"));
            assertEquals("the address a proxy passed on", "192.168.1.20", viewer.getString("address"));
            assertEquals("10.0.0.2", viewer.getString("via"));
            assertTrue(viewer.getBoolean("you"));
            assertFalse(viewer.getBoolean("control"));
        } finally {
            share.set(null, false);
        }
    }

    @Test
    public void phoneHealthReadsTheBattery() throws Exception {
        android.content.Intent battery = new android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED)
            .putExtra(android.os.BatteryManager.EXTRA_LEVEL, 40).putExtra(android.os.BatteryManager.EXTRA_SCALE, 50)
            .putExtra(android.os.BatteryManager.EXTRA_STATUS, android.os.BatteryManager.BATTERY_STATUS_CHARGING)
            .putExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 335);
        android.content.Context ctx = org.robolectric.RuntimeEnvironment.getApplication();
        ctx.sendStickyBroadcast(battery);
        org.json.JSONObject health = new org.json.JSONObject(com.miroir.diagnostics.PhoneHealth.json(ctx, null));
        assertEquals(80, health.getInt("battery"));
        assertTrue(health.getBoolean("charging"));
        assertEquals(33.5, health.getDouble("temp"), 0.01);
    }

    /** Off, auto quality keeps nothing: a size lowered then raised again is used as set once it's on. */
    @Test
    public void autoQualityOffFollowsTheSettings() throws Exception {
        service = org.robolectric.Robolectric.buildService(MiroirService.class).create().get();
        Field percent = MiroirService.class.getDeclaredField("sizePercent"), on = MiroirService.class.getDeclaredField("autoQuality");
        percent.setAccessible(true);
        on.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean autoOn = (java.util.concurrent.atomic.AtomicBoolean) on.get(null);
        Method limits = MiroirService.class.getDeclaredMethod("autoLimits");
        limits.setAccessible(true);
        try {
            autoOn.set(false);
            percent.set(null, 50);
            limits.invoke(service);
            percent.set(null, 100);
            limits.invoke(service);
            autoOn.set(true);
            Method now = MiroirService.class.getDeclaredMethod("percentNow");
            now.setAccessible(true);
            assertEquals("the stream uses the size as set", 100, now.invoke(null));
        } finally {
            autoOn.set(false);
            percent.set(null, 100);
        }
    }

    @Test
    public void pixelsHoldTheSizeAndH264TheFrameRate() {
        assertEquals(0, MiroirService.forcedLocks(false, false, false));
        assertEquals(AutoQuality.SIZE, MiroirService.forcedLocks(true, false, false));
        assertEquals(AutoQuality.FPS, MiroirService.forcedLocks(false, true, false));
    }

    @Test
    public void belowAFrameASecondTheRateStaysAndTheKeepaliveWaits() {
        assertEquals(AutoQuality.FPS, MiroirService.forcedLocks(false, false, true));
        assertEquals(2000, MiroirService.keepaliveMs(1000 / 24));
        assertEquals(2000, MiroirService.keepaliveMs(1000));
        assertEquals(5000, MiroirService.keepaliveMs(5000));
        assertEquals(100_000, MiroirService.keepaliveMs(100_000));
        assertEquals(5000, MiroirService.frameMs(5000, false, 1));
        // H.264 stays at a frame a second, which players and NVRs need
        assertEquals(1000, MiroirService.frameMs(5000, true, 1));
        assertEquals(41, MiroirService.frameMs(0, false, 24));
    }

    @Test
    public void aShareOfTheScreenKeepsItsShapeAndFollowsIt() {
        assertArrayEquals(new int[]{1080, 2364}, MiroirService.scaled(1080, 2364, 100));
        assertArrayEquals(new int[]{2364, 1080}, MiroirService.scaled(2364, 1080, 100));
        assertArrayEquals(new int[]{810, 1772}, MiroirService.scaled(1080, 2364, 75));
        assertArrayEquals("unfolded", new int[]{1076, 1038}, MiroirService.scaled(2152, 2076, 50));
    }

    @Test
    public void aShareOfTheScreenStaysEvenAndWithinWhatEncodersTake() {
        assertArrayEquals(new int[]{400, 240}, MiroirService.scaled(801, 481, 50));
        assertArrayEquals(new int[]{MiroirService.MIN_SIZE, MiroirService.MIN_SIZE}, MiroirService.scaled(200, 100, 10));
        assertArrayEquals(new int[]{MiroirService.MAX_SIZE, 2160}, MiroirService.scaled(7680, 2160, 100));
    }

    @Test
    public void capSizeLeavesSmallDisplaysAloneButEven() {
        assertArrayEquals(new int[]{800, 480}, MiroirService.computeCapSize(801, 481, 1920, 1080));
    }

    @Test
    public void requestHeadIsReadAcrossSplitPackets() throws IOException {
        String[] chunks = {"GET /stream HTTP/1.1\r\nHost: x\r\n", "Authorization: Basic YTpi\r\n", "\r\n"};
        InputStream in = new InputStream() {
            int i = 0;
            @Override public int read() { throw new UnsupportedOperationException(); }
            @Override public int read(byte[] b, int off, int len) {
                if (i >= chunks.length) return -1;
                byte[] c = chunks[i++].getBytes(StandardCharsets.UTF_8);
                System.arraycopy(c, 0, b, off, c.length);
                return c.length;
            }
        };
        String head = MiroirService.readRequestHead(in);
        assertNotNull(head);
        assertTrue(head.contains("Authorization: Basic YTpi"));
    }

    @Test
    public void newViewerGetsCurrentFrameImmediatelyThenUpdates() throws Exception {
        MiroirService.setHttpsEnabled(false);
        // Attached to a context, without onCreate starting the rest
        service = org.robolectric.Robolectric.buildService(MiroirService.class).get();
        service.installModules();
        setField("running", true);
        invoke("startHttpServer", new Class<?>[]{int.class}, 0);
        int port = awaitPort();

        byte[] first = {1, 2, 3, 4};
        invoke("publishFrame", new Class<?>[]{byte[].class}, (Object) first);

        try (Socket client = new Socket("127.0.0.1", port)) {
            client.setSoTimeout(3000);
            OutputStream out = client.getOutputStream();
            out.write("GET /stream HTTP/1.1\r\nHost: x\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = client.getInputStream();

            // A frame published before the viewer connected (static screen) must
            // still be delivered, not withheld until the screen changes.
            assertArrayEquals(first, readNextPart(in));

            byte[] second = {9, 8, 7};
            invoke("publishFrame", new Class<?>[]{byte[].class}, (Object) second);
            assertArrayEquals(second, readNextPart(in));
        }
    }

    /** One still picture, the newest one, behind the same PIN as /stream. */
    @Test
    public void snapshotIsTheNewestFrame() throws Exception {
        MiroirService.setHttpsEnabled(false);
        // Attached to a context, without onCreate starting the rest
        service = org.robolectric.Robolectric.buildService(MiroirService.class).get();
        service.installModules();
        setField("running", true);
        invoke("startHttpServer", new Class<?>[]{int.class}, 0);
        int port = awaitPort();
        byte[] frame = {(byte) 0xff, (byte) 0xd8, 5, 6, (byte) 0xff, (byte) 0xd9};
        invoke("publishFrame", new Class<?>[]{byte[].class}, (Object) frame);

        String head = get(port, "/snapshot.jpg");
        assertTrue(head, head.startsWith("HTTP/1.1 200"));
        assertTrue(head.contains("Content-Type: image/jpeg"));
        assertTrue(head.contains("Content-Length: " + frame.length));
        assertTrue(head.endsWith(new String(frame, StandardCharsets.ISO_8859_1)));

        MiroirService.setRequiredPin("4321");
        MiroirService.setAuthMode(MiroirService.AuthMode.PIN);
        String asked = get(port, "/snapshot.jpg");
        assertTrue(asked, asked.startsWith("HTTP/1.1 401") && asked.contains("WWW-Authenticate: Basic"));
        String basic = android.util.Base64.encodeToString("any:4321".getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
        assertTrue(getWith(port, "/snapshot.jpg", "Authorization: Basic " + basic).startsWith("HTTP/1.1 200"));
        assertTrue(get(port, "/snapshot.jpg?pin=4321").startsWith("HTTP/1.1 200"));
    }

    /**
     * Other websites can't read the stream: no wildcard CORS, and without a login a name that
     * isn't the phone's (a site pointing its own name at it) is refused.
     */
    @Test
    public void otherSitesCantReadTheStream() throws Exception {
        MiroirService.setHttpsEnabled(false);
        service = org.robolectric.Robolectric.buildService(MiroirService.class).get();
        service.installModules();
        setField("running", true);
        invoke("startHttpServer", new Class<?>[]{int.class}, 0);
        int port = awaitPort();
        invoke("publishFrame", new Class<?>[]{byte[].class}, (Object) new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xd9});

        String head = getAs(port, "/snapshot.jpg", "192.168.1.5:8080", "Origin: http://attacker.example");
        assertTrue(head, head.startsWith("HTTP/1.1 200"));
        assertFalse(head, head.toLowerCase(java.util.Locale.ROOT).contains("access-control-allow-origin"));
        // A printer's dashboard on the network (Mainsail, Fluidd) reads it with fetch()
        String local = getAs(port, "/snapshot.jpg", "192.168.1.5:8080", "Origin: http://voron.local");
        assertTrue(local, local.contains("Access-Control-Allow-Origin: http://voron.local\r\n"));
        for (String host : new String[]{"miroir.local:8080", "localhost:8080", "[fe80::1]:8080", "pixel", "phone.lan", "phone.tail1234.ts.net"}) {
            assertTrue(host, getAs(port, "/snapshot.jpg", host, null).startsWith("HTTP/1.1 200"));
        }
        for (String host : new String[]{"rebind.example:8080", "192.168.1.5.nip.io:8080", "miroir.local.evil.example"}) {
            assertTrue(host, getAs(port, "/snapshot.jpg", host, null).startsWith("HTTP/1.1 421"));
        }
        // With a PIN, the other site still has to give it
        MiroirService.setRequiredPin("4321");
        MiroirService.setAuthMode(MiroirService.AuthMode.PIN);
        assertTrue(getAs(port, "/snapshot.jpg", "phone.example.org", null).startsWith("HTTP/1.1 401"));
        assertTrue(getAs(port, "/snapshot.jpg?pin=4321", "phone.example.org", null).startsWith("HTTP/1.1 200"));
    }

    @Test
    public void noSnapshotWithoutAStream() throws Exception {
        MiroirService.setHttpsEnabled(false);
        // Attached to a context, without onCreate starting the rest
        service = org.robolectric.Robolectric.buildService(MiroirService.class).get();
        service.installModules();
        setField("running", true);
        invoke("startHttpServer", new Class<?>[]{int.class}, 0);
        int port = awaitPort();
        setField("running", false);
        assertTrue(get(port, "/snapshot.jpg").startsWith("HTTP/1.1 503"));
    }

    /** RTSP shares the web port: the server tells it from HTTP by its first line. */
    @Test
    public void rtspComesInOnTheWebPort() throws Exception {
        MiroirService.setHttpsEnabled(false);
        service = org.robolectric.Robolectric.buildService(MiroirService.class).create().get();
        setField("running", true);
        invoke("startHttpServer", new Class<?>[]{int.class}, 0);
        int port = awaitPort();
        Field on = MiroirService.class.getDeclaredField("rtspEnabled");
        on.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean rtsp = (java.util.concurrent.atomic.AtomicBoolean) on.get(null);
        String options = "OPTIONS rtsp://127.0.0.1:" + port + "/live RTSP/1.0\r\nCSeq: 7\r\n\r\n";
        try {
            rtsp.set(true);
            invoke("syncRtsp", new Class<?>[0]);
            String answer = rawExchange(port, options, "\r\n\r\n");
            assertTrue(answer, answer.startsWith("RTSP/1.0 200") && answer.contains("CSeq: 7") && answer.contains("DESCRIBE"));
            invoke("publishFrame", new Class<?>[]{byte[].class}, (Object) new byte[]{(byte) 0xff, (byte) 0xd8});
            assertTrue("HTTP still works on the same port", get(port, "/snapshot.jpg").startsWith("HTTP/1.1 200"));

            rtsp.set(false);
            invoke("syncRtsp", new Class<?>[0]);
            assertEquals("turned away while off", "", rawExchange(port, options, "\r\n\r\n"));
        } finally {
            rtsp.set(false);
        }
    }

    /** Sends {@code request} and reads until {@code end} or the end of the connection. */
    private static String rawExchange(int port, String request, String end) throws IOException {
        try (Socket client = new Socket("127.0.0.1", port)) {
            client.setSoTimeout(5000);
            client.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
            StringBuilder got = new StringBuilder();
            InputStream in = client.getInputStream();
            int b;
            while (got.indexOf(end) < 0 && (b = in.read()) != -1) got.append((char) b);
            return got.toString();
        }
    }

    /** ONVIF's SOAP comes in on the web port, past the page's PIN, and only while ONVIF is on. */
    @Test
    public void onvifAnswersOnTheWebPort() throws Exception {
        MiroirService.setHttpsEnabled(false);
        service = org.robolectric.Robolectric.buildService(MiroirService.class).create().get();
        setField("running", true);
        invoke("startHttpServer", new Class<?>[]{int.class}, 0);
        int port = awaitPort();
        MiroirService.setRequiredPin("4321");
        MiroirService.setAuthMode(MiroirService.AuthMode.PIN);
        Field on = MiroirService.class.getDeclaredField("onvifEnabled");
        on.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean onvif = (java.util.concurrent.atomic.AtomicBoolean) on.get(null);
        String soap = "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\"><s:Body>"
            + "<GetSystemDateAndTime xmlns=\"http://www.onvif.org/ver10/device/wsdl\"/></s:Body></s:Envelope>";
        try {
            onvif.set(true);
            String answer = post(port, "/onvif/device_service", soap);
            assertTrue(answer, answer.startsWith("HTTP/1.1 200") && answer.contains("application/soap+xml"));
            assertTrue(answer, answer.contains("<tt:UTCDateTime>"));
            onvif.set(false);
            assertTrue(post(port, "/onvif/device_service", soap).startsWith("HTTP/1.1 404"));
        } finally {
            onvif.set(false);
        }
    }

    /** With HTTPS on, NVRs still speak plain HTTP to ONVIF; everything else is sent to HTTPS. */
    @Test
    public void onvifAnswersPlainHttpWhileHttpsIsOn() throws Exception {
        android.content.Context ctx = org.robolectric.RuntimeEnvironment.getApplication();
        // A certificate of its own: the built-in one needs the phone's key store
        com.miroir.access.UserCertificate.install(ctx, getClass().getClassLoader().getResourceAsStream("certs/modern.p12"), "test-pass");
        service = org.robolectric.Robolectric.buildService(MiroirService.class).create().get();
        MiroirService.setHttpsEnabled(true);
        Field userCert = MiroirService.class.getDeclaredField("httpsUserCert");
        userCert.setAccessible(true);
        ((java.util.concurrent.atomic.AtomicBoolean) userCert.get(null)).set(true);
        setField("running", true);
        invoke("startHttpServer", new Class<?>[]{int.class}, 0);
        int port = awaitPort();
        Field on = MiroirService.class.getDeclaredField("onvifEnabled");
        on.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean onvif = (java.util.concurrent.atomic.AtomicBoolean) on.get(null);
        String soap = "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\"><s:Body>"
            + "<GetCapabilities xmlns=\"http://www.onvif.org/ver10/device/wsdl\"/></s:Body></s:Envelope>";
        try {
            onvif.set(true);
            String answer = post(port, "/onvif/device_service", soap);
            assertTrue(answer, answer.startsWith("HTTP/1.1 200"));
            // Addresses for the connection it came on, not https
            assertTrue(answer, answer.contains("<tt:XAddr>http://127.0.0.1:"));
            assertFalse(answer, answer.contains("https://"));
            String page = get(port, "/");
            assertTrue(page, page.startsWith("HTTP/1.1 301"));
            assertTrue(page, page.contains("Location: https://"));
        } finally {
            onvif.set(false);
            MiroirService.setHttpsEnabled(false);
            ((java.util.concurrent.atomic.AtomicBoolean) userCert.get(null)).set(false);
            com.miroir.access.UserCertificate.remove(ctx);
        }
    }

    private static String post(int port, String path, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        try (Socket client = new Socket("127.0.0.1", port)) {
            client.setSoTimeout(5000);
            OutputStream out = client.getOutputStream();
            // Head and body apart, as clients often send them
            out.write(("POST " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nContent-Type: application/soap+xml\r\n"
                + "Content-Length: " + b.length + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            try { Thread.sleep(50); } catch (InterruptedException ignored) {}
            out.write(b);
            out.flush();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = client.getInputStream().read(buf)) != -1) all.write(buf, 0, n);
            return new String(all.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** The whole answer to a GET, read as bytes kept one to one in the string. */
    private static String get(int port, String path) throws IOException { return getWith(port, path, null); }

    private static String getWith(int port, String path, String header) throws IOException { return getAs(port, path, "x", header); }

    private static String getAs(int port, String path, String host, String header) throws IOException {
        try (Socket client = new Socket("127.0.0.1", port)) {
            client.setSoTimeout(5000);
            client.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\n" + (header != null ? header + "\r\n" : "") + "\r\n")
                .getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = client.getInputStream().read(buf)) != -1) all.write(buf, 0, n);
            return new String(all.toByteArray(), StandardCharsets.ISO_8859_1);
        }
    }

    /** Stop comes in on the main thread, which must not wait for a viewer that takes no data. */
    @Test
    public void stoppingDoesNotWaitForAStuckViewer() throws Exception {
        MiroirService.setHttpsEnabled(false);
        service = org.robolectric.Robolectric.buildService(MiroirService.class).create().get();
        setField("running", true);
        invoke("startHttpServer", new Class<?>[]{int.class}, 0);
        int port = awaitPort();
        invoke("publishFrame", new Class<?>[]{byte[].class}, (Object) new byte[30_000_000]);

        try (Socket client = new Socket("127.0.0.1", port)) {
            client.getOutputStream().write("GET /stream HTTP/1.1\r\nHost: x\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            // The frame has started, so the rest of it is now stuck behind this viewer
            assertTrue(client.getInputStream().read() != -1);
            Thread.sleep(500);

            Thread stop = new Thread(() -> {
                try { invoke("stopCapture", new Class<?>[0]); } catch (Exception ignored) {}
            });
            stop.setDaemon(true);
            stop.start();
            stop.join(3000);
            boolean stuck = stop.isAlive();
            client.close();
            assertFalse("stopping waits for the viewer", stuck);
        }
    }

    /** The viewer page gets each picture followed at once by the next part's head, and no resend. */
    @Test
    public void thePageSeesEachPictureOnArrival() throws Exception {
        MiroirService.setHttpsEnabled(false);
        service = org.robolectric.Robolectric.buildService(MiroirService.class).create().get();
        setField("running", true);
        invoke("startHttpServer", new Class<?>[]{int.class}, 0);
        int port = awaitPort();
        byte[] frame = {(byte) 0xff, (byte) 0xd8, 7, 7, (byte) 0xff, (byte) 0xd9};
        invoke("publishFrame", new Class<?>[]{byte[].class}, (Object) frame);

        try (Socket client = new Socket("127.0.0.1", port)) {
            client.setSoTimeout(3000);
            client.getOutputStream().write("GET /stream?t=1&from=page HTTP/1.1\r\nHost: x\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            InputStream in = client.getInputStream();
            String part = "--frame\r\nContent-Type: image/jpeg\r\n\r\n";
            String want = "\r\n\r\n" + part + new String(frame, StandardCharsets.ISO_8859_1) + "\r\n" + part;
            StringBuilder got = new StringBuilder();
            while (!got.toString().endsWith(want)) {
                int b = in.read();
                assertTrue("stream ended: " + got, b != -1);
                got.append((char) b);
            }
            assertFalse("a length the page doesn't need", got.toString().contains("Content-Length: " + frame.length));
            // Nothing more until the keep-alive: the picture is already shown
            client.setSoTimeout(600);
            try {
                int b = in.read();
                fail("sent again after " + got.length() + " bytes: " + b);
            } catch (java.net.SocketTimeoutException expected) {
                // quiet, as it should be
            }
        }
    }

    /** Reads the stream up to the next multipart part and returns its body. */
    private static byte[] readNextPart(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int contentLength = -1;
        StringBuilder line = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            head.write(b);
            if (b == '\n') {
                String l = line.toString().trim();
                if (l.startsWith("Content-Length:")) {
                    contentLength = Integer.parseInt(l.substring(15).trim());
                } else if (l.isEmpty() && contentLength >= 0) {
                    break;
                }
                line.setLength(0);
            } else {
                line.append((char) b);
            }
        }
        assertTrue("no part header found", contentLength >= 0);
        byte[] body = new byte[contentLength];
        int read = 0;
        while (read < contentLength) {
            int n = in.read(body, read, contentLength - read);
            assertTrue(n > 0);
            read += n;
        }
        return body;
    }

    private int awaitPort() throws Exception {
        long deadline = System.currentTimeMillis() + 2000;
        Field f = MiroirService.class.getDeclaredField("serverSocket");
        f.setAccessible(true);
        while (System.currentTimeMillis() < deadline) {
            ServerSocket ss = (ServerSocket) f.get(service);
            if (ss != null && ss.getLocalPort() > 0) return ss.getLocalPort();
            Thread.sleep(10);
        }
        throw new AssertionError("server did not start");
    }

    /** With the camera alone, control needs nothing more than the setting: the camera is what is controlled. */
    @Test
    public void theCameraAloneNeedsOnlyTheSetting() throws Exception {
        service = org.robolectric.Robolectric.buildService(MiroirService.class).create().get();
        setField("controlRights", com.miroir.core.RemoteControl.Rights.UNLIMITED);
        java.lang.reflect.Method why = MiroirService.class.getDeclaredMethod("controlWhy");
        why.setAccessible(true);
        Field mode = MiroirService.class.getDeclaredField("cameraMode");
        mode.setAccessible(true);
        try {
            mode.set(null, Compositor.INSTEAD);
            assertEquals("", why.invoke(service));
            setField("controlRights", com.miroir.core.RemoteControl.Rights.NONE);
            assertEquals("disabled", why.invoke(service));
        } finally {
            mode.set(null, 0);
        }
    }

    private void invoke(String name, Class<?>[] types, Object... args) throws Exception {
        Method m = MiroirService.class.getDeclaredMethod(name, types);
        m.setAccessible(true);
        m.invoke(service, args);
    }

    private void setField(String name, Object value) throws Exception {
        Field f = MiroirService.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(service, value);
    }
}
