package com.miroir.onvif;

import com.miroir.core.AuthLimiter;
import com.miroir.core.OnvifCamera;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Not a test: the ONVIF module served on a local port, for checking a real NVR against it
 * without a phone (scripts/nvr-check.sh --stub). Skipped unless ONVIF_STUB_PORT is set.
 * GET /motion?on=true or ?on=false sets the motion state, GET /quit ends it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OnvifStub {

    @Test
    public void serve() throws Exception {
        String p = System.getenv("ONVIF_STUB_PORT");
        Assume.assumeTrue(p != null && !p.isEmpty());
        int port = Integer.parseInt(p);
        OnvifEvents events = new OnvifEvents();
        AuthLimiter limiter = new AuthLimiter(System::currentTimeMillis);
        OnvifCamera.Device device = new OnvifCamera.Device() {
            @Override public String scheme() { return "http"; }
            @Override public int httpPort() { return port; }
            @Override public boolean rtsp() { return true; }
            @Override public boolean h264() { return true; }
            @Override public int width() { return 1280; }
            @Override public int height() { return 720; }
            @Override public int fps() { return 24; }
            @Override public int quality() { return 70; }
            @Override public int bitrateKbps() { return 4000; }
            @Override public int h264Profile() { return 66; }
            @Override public com.miroir.core.Login login() { return null; }
            @Override public AuthLimiter limiter() { return limiter; }
            @Override public String deviceId() { return "6f1a2b3c-0000-4000-8000-00000000c1c1"; }
            @Override public String model() { return "Miroir stub"; }
            @Override public String version() { return "stub"; }
            @Override public boolean motionDetection() { return true; }
        };
        CountDownLatch quit = new CountDownLatch(1);
        ServerSocket server = new ServerSocket(port, 16, InetAddress.getByName("0.0.0.0"));
        // Pulls wait up to a minute each: one thread per request
        ExecutorService pool = Executors.newCachedThreadPool();
        pool.execute(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    pool.execute(() -> answer(s, device, events, quit));
                } catch (IOException e) {
                    return;
                }
            }
        });
        System.out.println("stub: ONVIF on port " + port);
        quit.await(30, TimeUnit.MINUTES);
        server.close();
        pool.shutdownNow();
    }

    private static void answer(Socket s, OnvifCamera.Device device, OnvifEvents events, CountDownLatch quit) {
        try (Socket socket = s) {
            socket.setSoTimeout(90_000);
            InputStream in = socket.getInputStream();
            String[] start = line(in).split(" ");
            String uri = start.length > 1 ? start[1] : "/";
            Map<String, String> headers = new HashMap<>();
            for (String h = line(in); !h.isEmpty(); h = line(in)) {
                int colon = h.indexOf(':');
                if (colon > 0) headers.put(h.substring(0, colon).trim().toLowerCase(Locale.ROOT), h.substring(colon + 1).trim());
            }
            byte[] data = new byte[Integer.parseInt(headers.getOrDefault("content-length", "0"))];
            for (int n = 0; n < data.length; ) {
                int r = in.read(data, n, data.length - n);
                if (r < 0) break;
                n += r;
            }
            String body = new String(data, StandardCharsets.UTF_8);
            String path = uri.contains("?") ? uri.substring(0, uri.indexOf('?')) : uri;
            if (path.startsWith("/onvif/")) {
                OnvifCamera.Response r = Onvif.handle(path, body, headers, headers.get("host"),
                    socket.getInetAddress().getHostAddress(), device, events);
                System.out.println("stub: " + path + " " + r.status + " " + action(body));
                send(socket, r.status, OnvifCamera.CONTENT_TYPE, r.body);
            } else if (path.equals("/motion")) {
                boolean on = uri.contains("on=true");
                events.motion(on, System.currentTimeMillis());
                System.out.println("stub: motion " + on + ", " + events.count() + " subscriptions");
                send(socket, 200, "text/plain", "motion " + on + "\n");
            } else if (path.equals("/quit")) {
                send(socket, 200, "text/plain", "bye\n");
                quit.countDown();
            } else {
                send(socket, 404, "text/plain", "not here\n");
            }
        } catch (IOException | RuntimeException e) {
            System.out.println("stub: " + e);
        }
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c = in.read(); c >= 0 && c != '\n'; c = in.read()) if (c != '\r') b.append((char) c);
        return b.toString();
    }

    private static String action(String body) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<(?:\\w+:)?Body[^>]*>\\s*<(?:\\w+:)?(\\w+)").matcher(body);
        return m.find() ? m.group(1) : "?";
    }

    private static void send(Socket socket, int status, String type, String body) throws IOException {
        byte[] out = body.getBytes(StandardCharsets.UTF_8);
        OutputStream os = socket.getOutputStream();
        os.write(("HTTP/1.1 " + status + (status == 200 ? " OK" : " Error") + "\r\nContent-Type: " + type
            + "\r\nContent-Length: " + out.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        os.write(out);
        os.flush();
    }
}
