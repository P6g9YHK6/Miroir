package com.miroir.dlna;

import com.miroir.core.TvLink;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DlnaSessionTest {
    private static final String DESCRIPTION = "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device>"
        + "<deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType><friendlyName>Kodi &amp; co</friendlyName><serviceList>"
        + "<service><serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType><controlURL>/cm/control</controlURL></service>"
        + "<service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><controlURL>/av/control</controlURL></service>"
        + "</serviceList></device></root>";

    @Test
    public void readsTheNameAndTheControlAddress() throws Exception {
        DlnaSession.Description d = DlnaSession.Description.parse("http://10.0.0.5:1497/desc.xml", DESCRIPTION);
        assertEquals("Kodi & co", d.name);
        assertEquals("http://10.0.0.5:1497/av/control", d.control);
        DlnaSession.Description based = DlnaSession.Description.parse("http://10.0.0.5:1497/desc.xml",
            DESCRIPTION.replace("<device>", "<URLBase>http://10.0.0.5:2000/</URLBase><device>"));
        assertEquals("http://10.0.0.5:2000/av/control", based.control);
        assertNull(DlnaSession.Description.parse("http://x/", "<root><friendlyName>Server</friendlyName></root>").control);
    }

    @Test
    public void readsPlainAndChunkedAnswers() throws Exception {
        DlnaSession.Reply r = DlnaSession.parse(new java.io.ByteArrayInputStream(
            "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello".getBytes(StandardCharsets.UTF_8)));
        assertEquals(200, r.code);
        assertEquals("hello", r.body);
        r = DlnaSession.parse(new java.io.ByteArrayInputStream(
            "HTTP/1.1 500 X\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n4\r\ndefg\r\n0\r\n\r\n".getBytes(StandardCharsets.UTF_8)));
        assertEquals(500, r.code);
        assertEquals("abcdefg", r.body);
    }

    @Test
    public void aCutChunkedAnswerIsNoCrash() throws Exception {
        // EOF inside a chunk-size line, and a size past the end
        DlnaSession.Reply r = DlnaSession.parse(new java.io.ByteArrayInputStream(
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n5".getBytes(StandardCharsets.UTF_8)));
        assertEquals("abc", r.body);
        r = DlnaSession.parse(new java.io.ByteArrayInputStream(
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n7fffffff\r\nab".getBytes(StandardCharsets.UTF_8)));
        assertEquals("ab", r.body);
        try {
            DlnaSession.parse(new java.io.ByteArrayInputStream(
                "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n-5\r\nab".getBytes(StandardCharsets.UTF_8)));
            throw new AssertionError("a negative chunk read");
        } catch (IOException expected) {
        }
    }

    /** Gives {@code s}, then fails the test if read again: the reply was whole without EOF. */
    private static InputStream open(String s) {
        java.io.ByteArrayInputStream data = new java.io.ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
        return new InputStream() {
            @Override public int read() { throw new UnsupportedOperationException(); }
            @Override public int read(byte[] b, int off, int len) {
                if (data.available() == 0) throw new AssertionError("waited for EOF");
                return data.read(b, off, Math.min(len, 7));
            }
        };
    }

    @Test
    public void aWholeReplyNeedsNoEof() throws Exception {
        assertEquals("hello", DlnaSession.parse(open("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello")).body);
        assertEquals("abcdefg", DlnaSession.parse(open(
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n4\r\ndefg\r\n0\r\n\r\n")).body);
    }

    @Test
    public void readsSearchAnswers() {
        assertEquals("http://10.0.0.5:1497/", DlnaFinder.location("HTTP/1.1 200 OK\r\nST: x\r\nLocation: http://10.0.0.5:1497/\r\n\r\n"));
        assertNull(DlnaFinder.location("NOTIFY * HTTP/1.1\r\nLOCATION: http://10.0.0.5:1497/\r\n\r\n"));
        assertTrue(new String(DlnaFinder.mSearch(), StandardCharsets.US_ASCII).contains("ST: " + DlnaFinder.RENDERER));
    }

    @Test
    public void setsTheStreamPlaysAndEndsWhenStoppedOnTheTv() throws Exception {
        DlnaSession.pollMs = 100;
        BlockingQueue<String> got = new LinkedBlockingQueue<>();
        String[] tvState = {"TRANSITIONING"};
        FakeTv tv = new FakeTv((action, body) -> {
            got.add(action + " " + body);
            if (action.equals("Play")) tvState[0] = "PLAYING";
            return "<s:Envelope><s:Body><u:R><CurrentTransportState>" + tvState[0] + "</CurrentTransportState></u:R></s:Body></s:Envelope>";
        });
        try {
            List<TvLink.State> states = new CopyOnWriteArrayList<>();
            String loc = "http://127.0.0.1:" + tv.port() + "/desc.xml";
            DlnaSession s = new DlnaSession(loc, null, (c, st) -> states.add(st), () -> -60_000);
            s.start(phone -> "http://" + phone.getHostAddress() + ":8080/live.mp4?cast=t0k&audio=aac");

            String set = got.poll(5, TimeUnit.SECONDS);
            assertTrue(set, set.startsWith("SetAVTransportURI "));
            assertTrue(set, set.contains("<CurrentURI>http://127.0.0.1:8080/live.mp4?cast=t0k&amp;audio=aac</CurrentURI>"));
            assertTrue(set, set.contains("video/mp4"));
            assertTrue(got.poll(5, TimeUnit.SECONDS).startsWith("Play "));
            for (int i = 0; i < 50 && s.state() != TvLink.State.PLAYING; i++) Thread.sleep(50);
            assertEquals(TvLink.State.PLAYING, s.state());
            assertEquals("Kodi & co", s.name());

            tvState[0] = "STOPPED";
            for (int i = 0; i < 50 && s.state() != TvLink.State.ENDED; i++) Thread.sleep(50);
            assertEquals(TvLink.State.ENDED, s.state());
            assertTrue(states.toString(), states.contains(TvLink.State.PLAYING));
        } finally {
            tv.close();
        }
    }

    @Test
    public void playsAgainWhenMiroirRestartedTheStream() throws Exception {
        DlnaSession.pollMs = 100;
        BlockingQueue<String> got = new LinkedBlockingQueue<>();
        String[] tvState = {"TRANSITIONING"};
        FakeTv tv = new FakeTv((action, body) -> {
            got.add(action);
            if (action.equals("Play")) tvState[0] = "PLAYING";
            return "<CurrentTransportState>" + tvState[0] + "</CurrentTransportState>";
        });
        try {
            DlnaSession s = new DlnaSession("http://127.0.0.1:" + tv.port() + "/desc.xml", "TV", (c, st) -> {},
                android.os.SystemClock::uptimeMillis);
            s.start(phone -> "http://x/live.mp4");
            for (int i = 0; i < 50 && s.state() != TvLink.State.PLAYING; i++) Thread.sleep(50);
            got.clear();
            tvState[0] = "STOPPED";
            String a;
            do { a = got.poll(5, TimeUnit.SECONDS); } while (a != null && !a.equals("SetAVTransportURI"));
            assertEquals("SetAVTransportURI", a);
            for (int i = 0; i < 50 && s.state() != TvLink.State.PLAYING; i++) Thread.sleep(50);
            assertEquals(TvLink.State.PLAYING, s.state());
            s.stop();
        } finally {
            tv.close();
        }
    }

    @Test
    public void stopTellsTheTvToStop() throws Exception {
        DlnaSession.pollMs = 100;
        BlockingQueue<String> got = new LinkedBlockingQueue<>();
        FakeTv tv = new FakeTv((action, body) -> {
            got.add(action);
            return "<CurrentTransportState>PLAYING</CurrentTransportState>";
        });
        try {
            DlnaSession s = new DlnaSession("http://127.0.0.1:" + tv.port() + "/desc.xml", "TV", (c, st) -> {}, () -> -60_000);
            s.start(phone -> "http://x/live.mp4");
            for (int i = 0; i < 50 && s.state() != TvLink.State.PLAYING; i++) Thread.sleep(50);
            s.stop();
            String a;
            do { a = got.poll(5, TimeUnit.SECONDS); } while (a != null && !a.equals("Stop"));
            assertEquals("Stop", a);
        } finally {
            tv.close();
        }
    }

    @Test
    public void aStopDuringAPollNeverPlaysAgain() throws Exception {
        // Stop comes while a poll is on its way, Miroir having just restarted the stream (going back
        // to MJPEG after the cast): the STOPPED answer is the stop's, not a restart's
        DlnaSession.pollMs = 100;
        BlockingQueue<String> got = new LinkedBlockingQueue<>();
        DlnaSession[] session = {null};
        boolean[] armed = {false};
        FakeTv tv = new FakeTv((action, body) -> {
            got.add(action);
            if (armed[0] && action.equals("GetTransportInfo")) {
                armed[0] = false;
                session[0].stop();
                return "<CurrentTransportState>STOPPED</CurrentTransportState>";
            }
            return "<CurrentTransportState>PLAYING</CurrentTransportState>";
        });
        try {
            DlnaSession s = new DlnaSession("http://127.0.0.1:" + tv.port() + "/desc.xml", "TV", (c, st) -> {},
                android.os.SystemClock::uptimeMillis);
            session[0] = s;
            s.start(phone -> "http://x/live.mp4");
            for (int i = 0; i < 50 && s.state() != TvLink.State.PLAYING; i++) Thread.sleep(50);
            assertEquals(TvLink.State.PLAYING, s.state());
            got.clear();
            armed[0] = true;
            String a;
            do { a = got.poll(5, TimeUnit.SECONDS); } while (a != null && !a.equals("Stop"));
            assertEquals("Stop", a);
            // Nothing plays again after the stop
            while ((a = got.poll(1, TimeUnit.SECONDS)) != null) {
                if (a.equals("SetAVTransportURI") || a.equals("Play")) throw new AssertionError("played again after Stop: " + a);
            }
        } finally {
            tv.close();
        }
    }

    @Test
    public void aStopDuringPlayComesAfterIt() throws Exception {
        DlnaSession.pollMs = 100;
        BlockingQueue<String> got = new LinkedBlockingQueue<>();
        DlnaSession[] session = {null};
        FakeTv tv = new FakeTv((action, body) -> {
            got.add(action);
            if (action.equals("SetAVTransportURI")) session[0].stop();
            return "<CurrentTransportState>PLAYING</CurrentTransportState>";
        });
        try {
            DlnaSession s = new DlnaSession("http://127.0.0.1:" + tv.port() + "/desc.xml", "TV", (c, st) -> {}, () -> -60_000);
            session[0] = s;
            s.start(phone -> "http://x/live.mp4");
            assertEquals("SetAVTransportURI", got.poll(5, TimeUnit.SECONDS));
            assertEquals("Stop", got.poll(5, TimeUnit.SECONDS));
            assertNull("nothing after Stop", got.poll(1, TimeUnit.SECONDS));
        } finally {
            tv.close();
        }
    }

    @Test
    public void aRefusedStreamFails() throws Exception {
        DlnaSession.pollMs = 100;
        FakeTv tv = new FakeTv((action, body) -> null);
        try {
            DlnaSession s = new DlnaSession("http://127.0.0.1:" + tv.port() + "/desc.xml", "TV", (c, st) -> {}, () -> -60_000);
            s.start(phone -> "http://x/live.mp4");
            for (int i = 0; i < 100 && s.state() != TvLink.State.FAILED; i++) Thread.sleep(50);
            assertEquals(TvLink.State.FAILED, s.state());
        } finally {
            tv.close();
        }
    }

    interface Soap { String answer(String action, String body); }

    /** A DLNA TV on loopback: its description, and SOAP answered by the test (null: a 500 fault). */
    private static final class FakeTv implements AutoCloseable {
        private final ServerSocket server;

        FakeTv(Soap soap) throws IOException {
            server = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
            Thread t = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket c = server.accept()) { serve(c, soap); } catch (IOException ignored) {}
                }
            });
            t.setDaemon(true);
            t.start();
        }

        int port() { return server.getLocalPort(); }

        @Override public void close() throws IOException { server.close(); }

        private static void serve(Socket c, Soap soap) throws IOException {
            InputStream in = c.getInputStream();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            while (!head.toString("UTF-8").endsWith("\r\n\r\n")) {
                int b = in.read();
                if (b < 0) return;
                head.write(b);
            }
            String h = head.toString("UTF-8");
            int len = 0;
            String action = "";
            for (String line : h.split("\r\n")) {
                String l = line.toLowerCase(Locale.ROOT);
                if (l.startsWith("content-length:")) len = Integer.parseInt(line.substring(15).trim());
                if (l.startsWith("soapaction:")) action = line.replaceAll(".*#|\"", "").trim();
            }
            byte[] body = new byte[len];
            for (int n = 0; n < len; ) n += in.read(body, n, len - n);
            String answer = h.startsWith("GET") ? DESCRIPTION : soap.answer(action, new String(body, StandardCharsets.UTF_8));
            int code = answer != null ? 200 : 500;
            if (answer == null) answer = "<errorDescription>Illegal MIME-Type</errorDescription>";
            byte[] b = answer.getBytes(StandardCharsets.UTF_8);
            OutputStream o = c.getOutputStream();
            o.write(("HTTP/1.1 " + code + " X\r\nContent-Type: text/xml\r\nContent-Length: " + b.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            o.write(b);
            o.flush();
        }
    }
}
