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

    @Test
    public void aHugeFieldLengthIsAnIoError() {
        // Field 6, length-delimited, with lengths near and past Integer.MAX_VALUE
        byte[][] bodies = {
            {0x32, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, 0x07, 'x'},
            {0x32, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, 0x0f, 'x'},
            {0x32, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, 0x20, 'x'},
        };
        for (byte[] b : bodies) {
            try {
                CastSession.decode(b);
                throw new AssertionError("decoded");
            } catch (java.io.IOException expected) {
            }
        }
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

    /**
     * The player starts behind: played fast until its clock runs at real time. Then the stream
     * ends as on a turn: loaded again on the same connection, and caught up again.
     */
    @Test
    public void catchesUpThenLoadsAgainAfterATurn() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            BlockingQueue<JSONObject> got = new LinkedBlockingQueue<>();
            Thread tv = new Thread(() -> turningTv(server, got));
            tv.start();
            List<TvLink.State> states = new CopyOnWriteArrayList<>();
            CastSession s = new CastSession("127.0.0.1", server.getLocalPort(), "Test TV",
                (h, p) -> new Socket(h, p), (c, st) -> states.add(st));
            s.start(phone -> "http://x/live.mp4");
            for (int session = 1; session <= 2; session++) {
                assertEquals("LOAD", nextOf(got, "LOAD", "SET_PLAYBACK_RATE").getString("type"));
                JSONObject fast = nextOf(got, "SET_PLAYBACK_RATE");
                assertEquals(CastSession.CATCH_UP_RATE, fast.getDouble("playbackRate"), 0);
                assertEquals(session, fast.getInt("mediaSessionId"));
                assertEquals(1.0, nextOf(got, "SET_PLAYBACK_RATE").getDouble("playbackRate"), 0);
            }
            tv.join(10_000);
            for (int i = 0; i < 50 && s.state() != TvLink.State.ENDED; i++) Thread.sleep(50);
            assertEquals(TvLink.State.ENDED, s.state());
            assertTrue("never failed: " + states, !states.contains(TvLink.State.FAILED));
        }
    }

    /** The next message of one of {@code types}, skipping pings and status requests. */
    private static JSONObject nextOf(BlockingQueue<JSONObject> q, String... types) throws InterruptedException {
        while (true) {
            JSONObject m = next(q);
            for (String t : types) if (t.equals(m.optString("type"))) return m;
        }
    }

    /** Plays at twice real time while sped up, at real time otherwise; ends its first stream. */
    private static void turningTv(ServerSocket server, BlockingQueue<JSONObject> got) {
        try (Socket c = server.accept()) {
            DataInputStream in = new DataInputStream(c.getInputStream());
            OutputStream out = c.getOutputStream();
            int session = 0;
            double rate = 1, clock = 100;
            long at = System.currentTimeMillis();
            while (true) {
                JSONObject json = new JSONObject(CastSession.read(in).payload);
                got.add(json);
                long now = System.currentTimeMillis();
                clock += rate * (now - at) / 1000.0;
                at = now;
                String type = json.optString("type");
                if ("LAUNCH".equals(type)) {
                    say(out, "receiver-0", CastSession.NS_RECEIVER, "{\"type\":\"RECEIVER_STATUS\",\"status\":{\"applications\":"
                        + "[{\"appId\":\"" + CastSession.RECEIVER_APP + "\",\"transportId\":\"t1\"}]}}");
                } else if ("LOAD".equals(type)) {
                    session++;
                    rate = 1;
                    playing(out, session, clock, rate);
                } else if ("SET_PLAYBACK_RATE".equals(type)) {
                    rate = json.getDouble("playbackRate");
                    playing(out, session, clock, rate);
                    if (rate == 1 && session == 1) {
                        // The stream closes for a turn: the old player says so twice
                        String idle = "{\"type\":\"MEDIA_STATUS\",\"status\":[{\"mediaSessionId\":1,\"playerState\":\"IDLE\",\"idleReason\":\"FINISHED\"}]}";
                        say(out, "t1", CastSession.NS_MEDIA, idle);
                        say(out, "t1", CastSession.NS_MEDIA, idle);
                    } else if (rate == 1) {
                        say(out, "t1", CastSession.NS_CONNECTION, "{\"type\":\"CLOSE\"}");
                        return;
                    }
                } else if ("GET_STATUS".equals(type) && json.has("mediaSessionId")) {
                    // Caught up after a second: from then on its clock runs at real time, rate or not
                    if (rate > 1 && clock > 101.5) rate = 1.0001;
                    playing(out, session, clock, rate);
                }
            }
        } catch (Exception ignored) {
            // The sender hung up
        }
    }

    private static void playing(OutputStream out, int session, double clock, double rate) throws Exception {
        say(out, "t1", CastSession.NS_MEDIA, "{\"type\":\"MEDIA_STATUS\",\"status\":[{\"mediaSessionId\":" + session
            + ",\"playerState\":\"PLAYING\",\"currentTime\":" + clock + ",\"playbackRate\":" + rate + "}]}");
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
