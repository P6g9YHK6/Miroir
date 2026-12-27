package com.miroir.cast;

import com.miroir.core.TvLink;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CastSessionTest {

    @Test
    public void messagesSurviveTheWire() throws Exception {
        byte[] framed = CastSession.encode(new CastSession.Message("a", "b", CastSession.NS_MEDIA, "{\"type\":\"PING\",\"é\":1}"));
        CastSession.Message m = CastSession.read(new DataInputStream(new ByteArrayInputStream(framed)));
        assertEquals("a", m.source);
        assertEquals("b", m.destination);
        assertEquals(CastSession.NS_MEDIA, m.namespace);
        assertEquals("{\"type\":\"PING\",\"é\":1}", m.payload);
    }

    /** A TV that launches the receiver, plays what it's given, then is stopped by its remote. */
    @Test
    public void launchesLoadsPlaysAndEndsWhenTheTvCloses() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            BlockingQueue<JSONObject> got = new LinkedBlockingQueue<>();
            Thread tv = new Thread(() -> fakeTv(server, got, true));
            tv.start();
            List<TvLink.State> states = new CopyOnWriteArrayList<>();
            CastSession s = new CastSession("127.0.0.1", server.getLocalPort(), "Test TV",
                (h, p) -> new Socket(h, p), (c, st) -> states.add(st));
            s.start(phone -> "http://" + phone.getHostAddress() + ":8080/live.mp4?cast=t0k");

            assertEquals("CONNECT", next(got).getString("type"));
            JSONObject launch = next(got);
            assertEquals("LAUNCH", launch.getString("type"));
            assertEquals(CastSession.RECEIVER_APP, launch.getString("appId"));
            assertEquals("CONNECT", next(got).getString("type"));
            JSONObject load = next(got);
            assertEquals("LOAD", load.getString("type"));
            JSONObject media = load.getJSONObject("media");
            assertEquals("http://127.0.0.1:8080/live.mp4?cast=t0k", media.getString("contentId"));
            assertEquals("LIVE", media.getString("streamType"));
            assertEquals("video/mp4", media.getString("contentType"));

            tv.join(5000);
            for (int i = 0; i < 50 && s.state() != TvLink.State.ENDED; i++) Thread.sleep(50);
            assertEquals(TvLink.State.ENDED, s.state());
            assertTrue("it played before it ended: " + states, states.contains(TvLink.State.PLAYING));
        }
    }

    @Test
    public void stopTellsTheTvToCloseThePlayer() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            BlockingQueue<JSONObject> got = new LinkedBlockingQueue<>();
            Thread tv = new Thread(() -> fakeTv(server, got, false));
            tv.start();
            CastSession s = new CastSession("127.0.0.1", server.getLocalPort(), "Test TV",
                (h, p) -> new Socket(h, p), (c, st) -> {});
            s.start(phone -> "http://x/live.mp4");
            JSONObject m;
            do { m = next(got); } while (!"LOAD".equals(m.getString("type")));
            for (int i = 0; i < 50 && s.state() != TvLink.State.PLAYING; i++) Thread.sleep(50);
            s.stop();
            do { m = next(got); } while ("PING".equals(m.getString("type")));
            assertEquals("STOP", m.getString("type"));
            tv.join(5000);
        }
    }

    private static JSONObject next(BlockingQueue<JSONObject> q) throws InterruptedException {
        JSONObject o = q.poll(5, TimeUnit.SECONDS);
        if (o == null) throw new AssertionError("the TV got nothing");
        return o;
    }

    private static void fakeTv(ServerSocket server, BlockingQueue<JSONObject> got, boolean closeAfterPlaying) {
        try (Socket c = server.accept()) {
            DataInputStream in = new DataInputStream(c.getInputStream());
            OutputStream out = c.getOutputStream();
            while (true) {
                CastSession.Message m = CastSession.read(in);
                JSONObject json = new JSONObject(m.payload);
                got.add(json);
                String type = json.optString("type");
                if ("LAUNCH".equals(type)) {
                    say(out, "receiver-0", CastSession.NS_RECEIVER, "{\"type\":\"RECEIVER_STATUS\",\"status\":{\"applications\":"
                        + "[{\"appId\":\"" + CastSession.RECEIVER_APP + "\",\"transportId\":\"t1\"}]}}");
                } else if ("LOAD".equals(type)) {
                    say(out, "t1", CastSession.NS_MEDIA, "{\"type\":\"MEDIA_STATUS\",\"status\":[{\"playerState\":\"PLAYING\"}]}");
                    if (closeAfterPlaying) {
                        say(out, "t1", CastSession.NS_CONNECTION, "{\"type\":\"CLOSE\"}");
                        return;
                    }
                } else if ("STOP".equals(type)) {
                    return;
                }
            }
        } catch (Exception ignored) {
            // The sender hung up
        }
    }

    private static void say(OutputStream out, String from, String ns, String json) throws Exception {
        out.write(CastSession.encode(new CastSession.Message(from, "sender-miroir", ns, json)));
        out.flush();
    }
}
