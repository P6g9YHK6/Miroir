package com.miroir.rtmp;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** The client against a server written apart from it: handshake, commands, chunks and control messages. */
public class RtmpSessionTest {

    @Test
    public void publishesInTheOrderServersExpect() throws Exception {
        try (FakeServer server = new FakeServer()) {
            RtmpSession s = RtmpSession.open(RtmpUrl.parse(server.url(), "secret-key"));
            assertNull(server.handshakeProblem);
            FakeServer.Msg size = server.next(1);
            assertEquals(Chunks.OUT_CHUNK, java.nio.ByteBuffer.wrap(size.payload).getInt());
            assertEquals(2, size.cs);

            FakeServer.Msg connect = server.command("connect");
            List<Object> c = connect.amf();
            assertEquals(1.0, c.get(1));
            @SuppressWarnings("unchecked") Map<String, Object> o = (Map<String, Object>) c.get(2);
            assertEquals("live", o.get("app"));
            assertEquals("rtmp://127.0.0.1:" + server.port() + "/live", o.get("tcUrl"));
            assertEquals("nonprivate", o.get("type"));

            List<Object> release = server.command("releaseStream").amf();
            assertEquals(Arrays.asList("releaseStream", 2.0, null, "secret-key"), release);
            assertEquals(Arrays.asList("FCPublish", 3.0, null, "secret-key"), server.command("FCPublish").amf());
            assertEquals(Arrays.asList("createStream", 4.0, null), server.command("createStream").amf());
            FakeServer.Msg publish = server.command("publish");
            assertEquals(Arrays.asList("publish", 5.0, null, "secret-key", "live"), publish.amf());
            assertEquals("publish goes on the stream createStream made", 1, publish.streamId);
            assertNull(s.failure());

            // Metadata, then a frame bigger than a chunk: one fmt 0 header, then fmt 3
            s.metadata(Flv.metadata(1280, 720, 30, 44100, 2));
            FakeServer.Msg meta = server.next(18);
            List<Object> m = meta.amf();
            assertEquals("@setDataFrame", m.get(0));
            assertEquals("onMetaData", m.get(1));
            @SuppressWarnings("unchecked") Map<String, Object> md = (Map<String, Object>) m.get(2);
            assertEquals(1280.0, md.get("width"));
            assertEquals(7.0, md.get("videocodecid"));
            assertEquals(10.0, md.get("audiocodecid"));
            assertEquals(Boolean.TRUE, md.get("stereo"));

            byte[] big = new byte[10_000];
            for (int i = 0; i < big.length; i++) big[i] = (byte) i;
            s.video(1234, big);
            FakeServer.Msg v = server.next(9);
            assertArrayEquals(big, v.payload);
            assertEquals(1234, v.timestamp);
            assertEquals(1, v.streamId);
            assertEquals(Arrays.asList(0, 3, 3), v.fmts);

            s.audio(1250, new byte[]{(byte) 0xaf, 1, 9});
            FakeServer.Msg a = server.next(8);
            assertEquals(1250, a.timestamp);
            assertEquals(Chunks.CS_AUDIO, a.cs);

            // Past 24 bits: the extended timestamp, repeated on each chunk (the fake server checks)
            s.video(0x1234567L, big);
            assertEquals(0x1234567L, server.next(9).timestamp);

            s.finish();
            assertEquals(Arrays.asList("FCUnpublish", 6.0, null, "secret-key"), server.command("FCUnpublish").amf());
            assertEquals("deleteStream", server.command("deleteStream").name());
        }
    }

    @Test
    public void answersPingsBandwidthAndTheAcknowledgementWindow() throws Exception {
        try (FakeServer server = new FakeServer()) {
            server.window = 100;
            server.ping = true;
            RtmpSession s = RtmpSession.open(RtmpUrl.parse(server.url(), "k"));
            // Set Peer Bandwidth gets a Window Acknowledgement Size back
            assertEquals(2_500_000, java.nio.ByteBuffer.wrap(server.next(5).payload).getInt());
            FakeServer.Msg pong = server.next(4);
            assertArrayEquals(new byte[]{0, 7, 0, 0, 0x30, 0x39}, pong.payload);
            FakeServer.Msg ack = server.next(3);
            long acked = java.nio.ByteBuffer.wrap(ack.payload).getInt() & 0xffffffffL;
            assertTrue("acknowledged " + acked, acked >= 100);
            s.close();
        }
    }

    @Test
    public void aRefusedConnectSaysWhyWithoutTheKey() throws Exception {
        try (FakeServer server = new FakeServer()) {
            server.refuseConnect = true;
            try {
                RtmpSession.open(RtmpUrl.parse(server.url(), "secret-key"));
                fail("connected");
            } catch (IOException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("NetConnection.Connect.Rejected"));
                assertFalse(e.getMessage(), e.getMessage().contains("secret-key"));
            }
        }
    }

    @Test
    public void aRefusedPublishSaysWhy() throws Exception {
        try (FakeServer server = new FakeServer()) {
            server.publishCode = "NetStream.Publish.BadName";
            try {
                RtmpSession.open(RtmpUrl.parse(server.url(), "secret-key"));
                fail("published");
            } catch (IOException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("BadName"));
                assertFalse(e.getMessage(), e.getMessage().contains("secret-key"));
            }
        }
    }

    @Test
    public void aServerGoingAwayIsNoticed() throws Exception {
        try (FakeServer server = new FakeServer()) {
            RtmpSession s = RtmpSession.open(RtmpUrl.parse(server.url(), "k"));
            server.drop();
            long end = System.currentTimeMillis() + 5000;
            while (s.failure() == null && System.currentTimeMillis() < end) Thread.sleep(20);
            assertTrue(s.failure() != null);
        }
    }

    /** What servers send: headers of each format, deltas, a changed chunk size and an abort. */
    @Test
    public void readsEveryHeaderFormat() throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        // Set Chunk Size 4 on chunk stream 2
        o.write(new byte[]{0x02, 0, 0, 0, 0, 0, 4, 1, 0, 0, 0, 0, 0, 0, 0, 4});
        // Type 0, stream 4: timestamp 100, 6 bytes of audio, in chunks of 4: then fmt 3
        o.write(new byte[]{0x04, 0, 0, 100, 0, 0, 6, 8, 1, 0, 0, 0, 1, 2, 3, 4, (byte) 0xc4, 5, 6});
        // Type 2: a delta of 20, same length and type
        o.write(new byte[]{(byte) 0x84, 0, 0, 20, 7, 8, 9, 10, (byte) 0xc4, 11, 12});
        // Type 3 starting a message: the delta again
        o.write(new byte[]{(byte) 0xc4, 13, 14, 15, 16, (byte) 0xc4, 17, 18});
        // Type 1: a delta of 5, new length 1, type 9; chunk stream 70 in the two-byte form
        o.write(new byte[]{0x00, 6, 0, 0, 1, 0, 0, 1, 9, 1, 0, 0, 0, 42});
        o.write(new byte[]{0x40, 6, 0, 0, 5, 0, 0, 1, 9, 43});
        Chunks c = new Chunks(new ByteArrayInputStream(o.toByteArray()), new ByteArrayOutputStream());
        assertEquals(1, c.next().type);
        Chunks.Message a = c.next();
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6}, a.payload);
        assertEquals(100, a.timestamp);
        assertEquals(1, a.streamId);
        Chunks.Message b = c.next();
        assertArrayEquals(new byte[]{7, 8, 9, 10, 11, 12}, b.payload);
        assertEquals(120, b.timestamp);
        assertEquals(140, c.next().timestamp);
        assertEquals(1, c.next().timestamp);
        Chunks.Message e = c.next();
        assertEquals(6, e.timestamp);
        assertEquals(9, e.type);
        assertArrayEquals(new byte[]{43}, e.payload);
    }

    /** A full header mid-message starts a new one: the cut one is dropped, with no overrun. */
    @Test
    public void aNewHeaderMidMessageDropsTheCutOne() throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        // 200 bytes of video announced, only the first 128-byte chunk sent
        o.write(new byte[]{0x04, 0, 0, 0, 0, 0, (byte) 200, 9, 1, 0, 0, 0});
        o.write(new byte[128]);
        // Then 10 bytes of audio on the same chunk stream
        o.write(new byte[]{0x04, 0, 0, 5, 0, 0, 10, 8, 1, 0, 0, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10});
        Chunks c = new Chunks(new ByteArrayInputStream(o.toByteArray()), new ByteArrayOutputStream());
        Chunks.Message m = c.next();
        assertEquals(8, m.type);
        assertEquals(5, m.timestamp);
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10}, m.payload);
    }
}
