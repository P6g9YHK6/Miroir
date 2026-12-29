package com.miroir.browsers;

import android.content.pm.PackageInfo;

import com.miroir.core.Browsers;
import com.miroir.core.DeadlineStream;
import com.miroir.core.ErrorReporter;
import com.miroir.core.FanOut;
import com.miroir.core.Hub;
import com.miroir.core.Part;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/** The viewer page, in any browser: the page, its events and its headset script. */
public final class BrowsersTarget implements Browsers {
    private static final long PING_MS = 2000;
    private Hub hub;
    final List<Page> pages = new CopyOnWriteArrayList<>();
    private final AtomicLong dropped = new AtomicLong();
    private volatile byte[] script;


    static final class Page {
        final OutputStream os;
        final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(64);
        Page(OutputStream os) { this.os = os; }
    }

    @Override public String id() { return "browsers"; }
    /** Its settings under the names they always had; a push's also as push_ and its id. */
    @Override public java.util.List<com.miroir.core.Setting> settings() { return java.util.Arrays.asList(com.miroir.core.Setting.toggle("browsers", null, false).hint("browsers_hint").view("switch_browsers"), com.miroir.core.Setting.who().view("slot_who_browsers")); }
    @Override public String label() { return "Browsers"; }
    @Override public String title(android.content.Context c) { return com.miroir.core.Words.get(c, "targets_browsers"); }

    /** Measured in real browsers by scripts/live-mp4-test.mjs; Light streams no sound in MP4. */
    @Override
    public List<Part.Use> worksWith() {
        boolean light = com.miroir.core.AppInfo.light;
        return Part.Use.list(
            new Part.Use("Chrome, Edge, Firefox", light ? "" : "Opus or AAC in MP4", true),
            new Part.Use("Safari", light ? "" : "AAC only in MP4", true));
    }
    /** The page's remote: touch, keys and the camera's buttons. */
    @Override public boolean controls() { return true; }
    @Override public void attach(Hub hub) { this.hub = hub; }

    /** The page plays whichever of these the build has. */
    @Override public Map<String, List<String>> plays() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("mp4", Arrays.asList("h264", "opus", "aac"));
        m.put("annexb", Collections.singletonList("h264"));
        m.put("webm", Collections.singletonList("opus"));
        m.put("wav", Collections.singletonList("pcm"));
        m.put("mjpeg", Collections.singletonList("jpeg"));
        return m;
    }

    @Override public List<String> needs() { return Collections.emptyList(); }

    @Override public void push(String json) {
        if (pages.isEmpty()) return;
        byte[] msg = ("data:" + json + "\n\n").getBytes(StandardCharsets.UTF_8);
        for (Page p : pages) {
            if (!p.queue.offer(msg)) {
                // 64 events behind: it isn't reading. The page reconnects and gets the state anew
                dropped.incrementAndGet();
                pages.remove(p);
                hangUp(p.os);
            }
        }
    }

    @Override public void serve(String path, Socket socket, Map<String, String> headers, String query) throws IOException {
        if ("/events".equals(path)) events(socket, headers);
        else if ("/vr.js".equals(path)) script(socket, headers);
        else page(socket, headers, query);
    }

    private void page(Socket socket, Map<String, String> headers, String query) throws IOException {
        String accept = headers.get("accept-encoding");
        boolean gzip = accept != null && accept.toLowerCase(Locale.ROOT).contains("gzip");
        byte[] body = hub.page(query, headers, gzip);
        // The language can come from a cookie, and the page can carry the PIN: never cache it
        byte[] head = ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n"
            + (gzip ? "Content-Encoding: gzip\r\n" : "") + "Vary: Accept-Encoding\r\n"
            + "Cache-Control: no-store\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8);
        // One write, so headers and page leave together instead of a small packet first
        byte[] all = new byte[head.length + body.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(body, 0, all, head.length, body.length);
        OutputStream os = socket.getOutputStream();
        os.write(all);
        os.flush();
        socket.close();
    }

    /** The page's events: its state first, then news as it comes and a heartbeat in between. */
    private void events(Socket socket, Map<String, String> headers) {
        Page page = null;
        try {
            socket.setTcpNoDelay(true);
            OutputStream os = new DeadlineStream(socket, 8 * 1024) {
                @Override public synchronized void write(byte[] b, int off, int len) throws IOException {
                    super.write(b, off, len);
                    FanOut.BYTES_SENT.addAndGet(len);
                }
            };
            os.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\n"
                + "Access-Control-Allow-Origin: *\r\nConnection: keep-alive\r\n\r\n" + hub.pageState())
                .getBytes(StandardCharsets.UTF_8));
            os.flush();
            page = new Page(os);
            pages.add(page);
            // The heartbeat carries the real frame rate: the page tells a dead connection by it, and
            // browsers don't report MJPEG frames one by one
            long[] last = hub.counters();
            long nextPing = android.os.SystemClock.uptimeMillis() + PING_MS;
            while (!socket.isClosed()) {
                long wait = nextPing - android.os.SystemClock.uptimeMillis();
                byte[] news = wait > 0 ? page.queue.poll(wait, TimeUnit.MILLISECONDS) : null;
                if (news != null) {
                    os.write(news);
                    os.flush();
                    continue;
                }
                if (android.os.SystemClock.uptimeMillis() < nextPing) continue;
                nextPing += PING_MS;
                long[] now = hub.counters();
                long frames = now[0] - last[0];
                float fps = frames * 1000f / PING_MS;
                String ping = hub.heartbeat(fps, (now[1] - last[1]) * 8 / PING_MS,
                    frames > 0 ? (now[2] - last[2]) / frames : 0, socket, headers);
                last = now;
                os.write(("data:" + ping + "\n\n").getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // the page went away
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "SSE stream error: " + e.getMessage(), e);
        } finally {
            if (page != null) pages.remove(page);
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    /** assets/vr.js, gzipped once: the headset view. */
    private void script(Socket socket, Map<String, String> headers) throws IOException {
        byte[] gz = script;
        if (gz == null) {
            try (InputStream in = hub.context().getAssets().open("vr.js")) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                script = gz = gzip(out.toByteArray());
            }
        }
        // A new version of the app may change it
        String tag = "\"" + version() + "-" + gz.length + "\"";
        boolean same = tag.equals(headers.get("if-none-match"));
        String accept = headers.get("accept-encoding");
        if (!same && (accept == null || !accept.toLowerCase(Locale.ROOT).contains("gzip"))) {
            hub.httpError(socket, 406, "Not Acceptable");
            return;
        }
        byte[] head = ("HTTP/1.1 " + (same ? "304 Not Modified" : "200 OK") + "\r\nContent-Type: text/javascript; charset=utf-8\r\n"
            + (same ? "" : "Content-Encoding: gzip\r\nContent-Length: " + gz.length + "\r\n")
            + "Cache-Control: no-cache\r\nETag: " + tag + "\r\nVary: Accept-Encoding\r\nConnection: close\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8);
        OutputStream os = socket.getOutputStream();
        os.write(head);
        if (!same) os.write(gz);
        os.flush();
        socket.close();
    }

    @SuppressWarnings("deprecation")
    private long version() {
        try {
            PackageInfo p = hub.context().getPackageManager().getPackageInfo(hub.context().getPackageName(), 0);
            return p.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    static byte[] gzip(byte[] raw) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length / 3);
        try (GZIPOutputStream z = new GZIPOutputStream(out) { { def.setLevel(Deflater.BEST_COMPRESSION); } }) {
            z.write(raw);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    private static void hangUp(OutputStream os) {
        Thread t = new Thread(() -> { try { os.close(); } catch (IOException ignored) {} }, "HangUp");
        t.setDaemon(true);
        t.start();
    }

    @Override public int pages() { return pages.size(); }
    @Override public long dropped() { return dropped.get(); }

    @Override public void closeAll() {
        for (Page p : pages) hangUp(p.os);
        pages.clear();
    }

    /** Pages connect by themselves: nothing to start. */
    @Override public void detach() { closeAll(); }
}
