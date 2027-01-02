package com.miroir.rtmp;

import com.miroir.core.Hub;
import com.miroir.core.Push;
import com.miroir.core.SoundTrack;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** The module as the service drives it: settings in, the encoders' output to a server, failures and stop. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RtmpTargetTest {
    private static final byte[] SPS = {0x67, 0x42, (byte) 0xc0, 0x1f}, PPS = {0x68, (byte) 0xce, 0x3c, (byte) 0x80};
    private static final SoundTrack AAC = new SoundTrack("aac", 44100, 2, new byte[]{0x12, 0x10});

    private final Map<String, Object> state = new ConcurrentHashMap<>();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private volatile boolean paused;

    private Hub hub() {
        return (Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, args) -> {
            calls.add(m.getName() + (args != null && args.length > 1 ? " " + args[0] + " " + args[1] : ""));
            switch (m.getName()) {
                case "paused": return paused;
                case "soundOnly": return false;
                case "sound": return AAC;
                default: return null;
            }
        });
    }

    private static void await(BooleanSupplier ok, String what) throws InterruptedException {
        long end = System.currentTimeMillis() + 8000;
        while (!ok.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("Never " + what);
            Thread.sleep(20);
        }
    }

    private static byte[] frame(boolean key, int n) {
        return key ? new byte[]{0, 0, 0, 1, 0x67, 0x42, 0, 0, 0, 1, 0x68, 0x01, 0, 0, 0, 1, 0x65, (byte) 0x88, (byte) n}
            : new byte[]{0, 0, 0, 1, 0x41, (byte) 0x9a, (byte) n};
    }

    @Test
    public void pushesFramesAndSoundThenStopsPolitely() throws Exception {
        try (FakeServer server = new FakeServer()) {
            RtmpTarget t = new RtmpTarget();
            t.attach(hub());
            // The encoder settled before the push started
            t.videoFormat(SPS, PPS, 320, 240);
            t.start(server.url(), "secret-key");
            assertTrue(calls.contains("needH264 rtmp true"));
            assertTrue(calls.contains("pushing rtmp true"));
            assertTrue(calls.contains("soundWanted aac true"));
            await(() -> t.state() == Push.State.LIVE, "live");
            assertTrue("a keyframe asked for", calls.contains("requestKeyframe"));

            byte[] p0 = frame(false, 0);
            t.videoFrame(p0, p0.length, 900_000, false);   // before any keyframe: dropped
            byte[] k = frame(true, 1);
            t.videoFrame(k, k.length, 1_000_000, true);
            t.soundPacket(AAC, new byte[]{0x21, 0x22}, 1024, 1_010_000);
            byte[] p = frame(false, 2);
            t.videoFrame(p, p.length, 1_033_333, false);

            FakeServer.Msg meta = server.next(18);
            assertEquals("onMetaData", meta.amf().get(1));
            FakeServer.Msg config = server.next(9);
            assertEquals(0x17, config.payload[0]);
            assertEquals("sequence header first", 0, config.payload[1]);
            FakeServer.Msg key = server.next(9);
            assertEquals(0x17, key.payload[0]);
            assertEquals(1, key.payload[1]);
            assertEquals("SPS and PPS left out of the frame", 5 + 4 + 3, key.payload.length);
            assertEquals(0, key.timestamp);
            FakeServer.Msg aacConfig = server.next(8);
            assertEquals(0, aacConfig.payload[1]);
            FakeServer.Msg sound = server.next(8);
            assertEquals(1, sound.payload[1]);
            assertEquals(10, sound.timestamp);
            FakeServer.Msg inter = server.next(9);
            assertEquals(0x27, inter.payload[0]);
            assertEquals(33, inter.timestamp);

            t.stop();
            assertEquals("FCUnpublish", server.command("FCUnpublish").name());
            assertEquals(Push.State.OFF, t.state());
            assertTrue(calls.contains("pushing rtmp false"));
            assertTrue(calls.contains("needH264 rtmp false"));
            assertTrue(calls.contains("soundWanted aac false"));
        }
    }

    /** The phone turns: the push goes on, with new metadata and a new sequence header before the new keyframe. */
    @Test
    public void aTurnSendsANewSequenceHeaderInTheSameStream() throws Exception {
        byte[] turnedSps = {0x67, 0x4d, (byte) 0x40, 0x1f};
        try (FakeServer server = new FakeServer()) {
            RtmpTarget t = new RtmpTarget();
            t.attach(hub());
            t.videoFormat(SPS, PPS, 320, 240);
            t.start(server.url(), "k");
            await(() -> t.state() == Push.State.LIVE, "live");
            byte[] k = frame(true, 1);
            t.videoFrame(k, k.length, 1_000_000, true);
            byte[] p = frame(false, 2);
            t.videoFrame(p, p.length, 1_033_333, false);

            t.videoReplaced();
            t.videoFormat(turnedSps, PPS, 240, 320);
            byte[] early = frame(false, 3);
            t.videoFrame(early, early.length, 1_400_000, false);   // not a keyframe: the new one comes first
            byte[] k2 = frame(true, 4);
            t.videoFrame(k2, k2.length, 1_500_000, true);

            assertEquals(320.0, ((Map<?, ?>) server.next(18).amf().get(2)).get("width"));
            assertEquals("sequence header", 0, server.next(9).payload[1]);
            assertEquals(1, server.next(9).payload[1]);
            assertEquals(0x27, server.next(9).payload[0]);
            assertEquals("new metadata", 240.0, ((Map<?, ?>) server.next(18).amf().get(2)).get("width"));
            FakeServer.Msg config = server.next(9);
            assertEquals("a new sequence header", 0, config.payload[1]);
            assertEquals("with the new SPS", 0x4d, config.payload[6]);
            FakeServer.Msg key = server.next(9);
            assertEquals("then the new keyframe", 0x17, key.payload[0]);
            assertEquals(1, key.payload[1]);
            assertEquals("on the same clock", 500, key.timestamp);
            assertEquals("one connection throughout", 1, server.connections);
            t.stop();
        }
    }

    /** Frames held back while paused: after resuming, nothing goes out before a keyframe. */
    @Test
    public void afterAPauseTheNextFrameSentIsAKeyframe() throws Exception {
        try (FakeServer server = new FakeServer()) {
            RtmpTarget t = new RtmpTarget();
            t.attach(hub());
            t.videoFormat(SPS, PPS, 320, 240);
            t.start(server.url(), "k");
            await(() -> t.state() == Push.State.LIVE, "live");
            byte[] k = frame(true, 1);
            t.videoFrame(k, k.length, 1_000_000, true);
            byte[] p = frame(false, 2);
            t.videoFrame(p, p.length, 1_033_333, false);
            paused = true;
            byte[] held = frame(false, 3);
            t.videoFrame(held, held.length, 1_066_666, false);
            paused = false;
            byte[] after = frame(false, 4);
            t.videoFrame(after, after.length, 1_100_000, false);
            byte[] k2 = frame(true, 5);
            t.videoFrame(k2, k2.length, 1_200_000, true);

            assertEquals("sequence header", 0, server.next(9).payload[1]);
            assertEquals(0x17, server.next(9).payload[0]);
            assertEquals(0x27, server.next(9).payload[0]);
            FakeServer.Msg next = server.next(9);
            assertEquals("a keyframe first after the pause", 0x17, next.payload[0]);
            assertEquals(200, next.timestamp);
            t.stop();
        }
    }

    @Test
    public void connectsAgainAfterTheServerGoesAway() throws Exception {
        try (FakeServer server = new FakeServer()) {
            RtmpTarget t = new RtmpTarget();
            t.attach(hub());
            t.start(server.url(), "secret-key");
            await(() -> t.state() == Push.State.LIVE, "live");
            server.drop();
            await(() -> t.state() == Push.State.RETRYING, "retrying");
            assertNotNull(t.error());
            assertFalse(t.error().contains("secret-key"));
            await(() -> t.state() == Push.State.LIVE && server.connections == 2, "live again");
            // The same settings again change nothing
            t.start(server.url(), "secret-key");
            assertEquals(2, server.connections);
            t.stop();
        }
    }

    @Test
    public void aRefusalIsShownAndTriedAgain() throws Exception {
        try (FakeServer server = new FakeServer()) {
            server.publishCode = "NetStream.Publish.BadName";
            RtmpTarget t = new RtmpTarget();
            t.attach(hub());
            t.start(server.url(), "secret-key");
            await(() -> t.state() == Push.State.RETRYING, "retrying");
            assertTrue(t.error(), t.error().contains("BadName"));
            assertFalse(t.error().contains("secret-key"));
            t.stop();
        }
    }

    @Test
    public void notAnAddress() {
        RtmpTarget t = new RtmpTarget();
        t.attach(hub());
        t.start("http://example.com/live", "k");
        assertEquals(Push.State.OFF, t.state());
        assertNotNull(t.error());
        assertFalse(calls.contains("pushing rtmp true"));
    }
}
