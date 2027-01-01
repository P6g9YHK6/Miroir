package com.miroir.mjpeg;

import com.miroir.core.DeadlineStream;
import com.miroir.core.ErrorReporter;
import com.miroir.core.FanOut;
import com.miroir.core.Format;
import com.miroir.core.Hub;
import com.miroir.core.JpegFrames;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * {@code /stream}, the JPEGs as MJPEG (one sender loop per viewer, so a slow one can't hold up
 * the others), and {@code /snapshot.jpg}, one picture whatever the codec.
 */
public final class MjpegFormat implements Format {
    private static final byte[] CRLF = {'\r', '\n'};
    // The next part's head, with no length: a browser shows a part once the next one starts
    private static final byte[] NEXT = "\r\n--frame\r\nContent-Type: image/jpeg\r\n\r\n".getBytes(StandardCharsets.UTF_8);
    private Hub hub;
    private final List<Viewer> viewers = new CopyOnWriteArrayList<>();
    // The JPEGs made at the last look at the viewers
    private int madeSeen;

    @Override public String id() { return "mjpeg"; }
    @Override public String label() { return "MJPEG"; }
    @Override public boolean reportsPace() { return true; }
    @Override public List<String> carries() { return Collections.singletonList("jpeg"); }
    @Override public List<String> paths() { return Arrays.asList("/stream", "/snapshot.jpg"); }
    @Override public void attach(Hub hub) { this.hub = hub; }

    private static final class Viewer extends DeadlineStream {
        /** New frames written, and how many of them the last look at the viewers saw. */
        volatile int sent;
        int sentSeen;
        boolean seen;

        Viewer(Socket socket, int size) throws IOException { super(socket, size); }

        @Override public synchronized void write(byte[] b, int off, int len) throws IOException {
            super.write(b, off, len);
            FanOut.BYTES_SENT.addAndGet(len);
        }

        @Override public synchronized void write(int b) throws IOException {
            super.write(b);
            FanOut.BYTES_SENT.incrementAndGet();
        }
    }

    @Override public void serve(String path, Socket socket, Map<String, String> headers, String query) throws IOException {
        if ("/snapshot.jpg".equals(path)) snapshot(socket, headers); else stream(socket, headers, fromPage(query));
    }

    /** The viewer page, which takes parts without a length: other readers need it. */
    static boolean fromPage(String query) {
        if (query == null) return false;
        for (String p : query.split("&")) if (p.equals("from=page")) return true;
        return false;
    }

    /**
     * For the viewer page each JPEG is followed at once by the next part's head, so the browser
     * shows it on arrival instead of when the next frame comes: no resend is needed to show the
     * last one. Other readers get parts with their length, each whole.
     */
    private void stream(Socket socket, Map<String, String> headers, boolean early) {
        Viewer os = null;
        int viewer = 0;
        try {
            String codec = hub.pictureCodec();
            if (codec == null) { hub.httpError(socket, 503, "Stream not active"); return; }
            if (!"jpeg".equals(codec)) { hub.httpError(socket, 503, "Stream is in H.264 mode, see /video.mp4"); return; }
            os = new Viewer(socket, 64 * 1024);
            os.write(("HTTP/1.1 200 OK\r\n"
                // Each part starts with "--" and the boundary (RFC 2046): "--frame". Browsers forgive a
                // boundary of "--frame", but Fluidd and other careful readers don't
                + "Content-Type: multipart/x-mixed-replace; boundary=frame\r\n"
                // A printer's dashboard on the same network reads it with fetch()
                + com.miroir.core.Lan.corsFor(headers.get("origin"))
                + "Cache-Control: no-cache\r\nConnection: keep-alive\r\n\r\n"
                + (early ? "--frame\r\nContent-Type: image/jpeg\r\n\r\n" : ""))
                .getBytes(StandardCharsets.UTF_8));
            os.flush();
            // The small head after a picture must not wait for the picture's last packet to be acknowledged
            if (early) socket.setTcpNoDelay(true);
            // A slow viewer gets the newest picture, not old ones queued in the phone
            FanOut.holdLittle(socket, true);
            viewer = hub.viewerJoined(socket, headers, "MJPEG");
            viewers.add(os);
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Video client connected (total=" + viewers.size() + ")");
            // Wakes the capture and the encoder: neither runs while nobody is watching
            hub.viewersChanged(false);

            long lastSent = -1;
            boolean fresh = false;
            while ("jpeg".equals(hub.pictureCodec())) {
                JpegFrames.Frame frame = hub.awaitJpeg(lastSent, fresh && !early);
                if (frame == null) continue;
                // Held until written: its buffer isn't used for a new frame meanwhile
                long seq = frame.seq;
                try {
                    if (hub.pictureCodec() == null) break;
                    if (early) {
                        os.write(frame.data(), 0, frame.length());
                        os.write(NEXT);
                    } else {
                        os.write(("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: "
                            + frame.length() + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                        os.write(frame.data(), 0, frame.length());
                        os.write(CRLF);
                    }
                    os.flush();
                } finally {
                    frame.release();
                }
                fresh = seq != lastSent;
                if (fresh) os.sent++;
                lastSent = seq;
            }
        } catch (IOException e) {
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Video client disconnected");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "MJPEG stream error: " + e.getMessage(), e);
        } finally {
            hub.viewerLeft(viewer);
            if (os != null && viewers.remove(os)) hub.viewersChanged(false);
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private void snapshot(Socket socket, Map<String, String> headers) {
        try {
            if (hub.pictureCodec() == null) { hub.httpError(socket, 503, "Stream not active"); return; }
            byte[] jpeg = hub.snapshot();
            if (jpeg == null) { hub.httpError(socket, 503, "No picture yet"); return; }
            OutputStream os = new BufferedOutputStream(socket.getOutputStream(), 16 * 1024);
            os.write(("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: " + jpeg.length + "\r\n"
                + com.miroir.core.Lan.corsFor(headers.get("origin"))
                + "Cache-Control: no-store\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
            os.write(jpeg);
            os.flush();
            FanOut.BYTES_SENT.addAndGet(jpeg.length);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // went away
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    @Override public int viewers() { return viewers.size(); }

    /** The share of the JPEGs made since the last look that the slowest viewer got. */
    @Override public synchronized float worstDelivered() {
        int now = hub == null ? 0 : hub.jpegsMade();
        int made = now - madeSeen;
        madeSeen = now;
        float worst = -1;
        for (Viewer v : viewers) {
            int got = v.sent - v.sentSeen;
            v.sentSeen = v.sent;
            // A viewer just in has seen only part of the interval
            if (!v.seen) { v.seen = true; continue; }
            if (made > 0) worst = Math.min(worst < 0 ? 1 : worst, Math.min(1f, got / (float) made));
        }
        return worst;
    }

    /** Never on the calling thread: closing an HTTPS connection sends a goodbye, which can block. */
    @Override public void closeAll() {
        for (Viewer v : viewers) {
            Thread t = new Thread(() -> { try { v.close(); } catch (IOException ignored) {} }, "HangUp");
            t.setDaemon(true);
            t.start();
        }
        viewers.clear();
    }
}
