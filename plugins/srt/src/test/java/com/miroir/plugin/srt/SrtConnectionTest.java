package com.miroir.plugin.srt;

import org.junit.After;
import org.junit.Test;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Against a listener of its own on the computer, which speaks just enough SRT. */
public class SrtConnectionTest {
    private DatagramSocket server;
    private final BlockingQueue<ByteBuffer> got = new LinkedBlockingQueue<>();
    private volatile SocketAddress caller;
    private volatile String streamId;
    private volatile int latency, refuse;

    private int listen() throws Exception {
        server = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        Thread t = new Thread(() -> {
            byte[] in = new byte[1500];
            while (!server.isClosed()) {
                try {
                    DatagramPacket p = new DatagramPacket(in, in.length);
                    server.receive(p);
                    ByteBuffer b = ByteBuffer.wrap(java.util.Arrays.copyOf(in, p.getLength()));
                    caller = p.getSocketAddress();
                    if (b.getInt(0) == (0x80000000 | (SrtConnection.HANDSHAKE << 16))) answer(b);
                    else got.add(b);
                } catch (Exception e) {
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
        return server.getLocalPort();
    }

    private void answer(ByteBuffer b) throws Exception {
        int type = b.getInt(16 + 20);
        ByteBuffer r = ByteBuffer.allocate(16 + 48);
        r.putInt(0x80000000).putInt(0).putInt(0).putInt(b.getInt(16 + 24));
        r.putInt(5);
        r.putInt(type == SrtConnection.INDUCTION ? SrtConnection.MAGIC : 0);
        r.putInt(b.getInt(16 + 8)).putInt(1500).putInt(8192);
        if (type == SrtConnection.INDUCTION) {
            r.putInt(SrtConnection.INDUCTION).putInt(777).putInt(0xC00C1E);
        } else {
            assertEquals(0xC00C1E, b.getInt(16 + 28));
            // HSREQ, then the stream id with each word's bytes reversed
            int at = 16 + 48;
            while (at + 4 <= b.limit()) {
                int ext = b.getShort(at) & 0xFFFF, words = b.getShort(at + 2) & 0xFFFF;
                if (ext == 1) latency = b.getShort(at + 12) & 0xFFFF;
                if (ext == 5) {
                    byte[] sid = new byte[words * 4];
                    for (int w = 0; w < words; w++) for (int k = 0; k < 4; k++) sid[w * 4 + k] = b.get(at + 4 + w * 4 + 3 - k);
                    streamId = new String(sid, StandardCharsets.UTF_8).replace("\0", "");
                }
                at += 4 + words * 4;
            }
            r.putInt(refuse != 0 ? refuse : SrtConnection.CONCLUSION).putInt(777).putInt(0);
        }
        server.send(new DatagramPacket(r.array(), r.capacity(), caller));
    }

    private void control(int type, int info, int... cif) throws Exception {
        ByteBuffer b = ByteBuffer.allocate(16 + cif.length * 4);
        b.putInt(0x80000000 | (type << 16)).putInt(info).putInt(0).putInt(0);
        for (int v : cif) b.putInt(v);
        server.send(new DatagramPacket(b.array(), b.capacity(), caller));
    }

    private ByteBuffer next(boolean control) throws Exception {
        while (true) {
            ByteBuffer b = got.poll(3, TimeUnit.SECONDS);
            assertNotNull("Nothing came", b);
            if ((b.getInt(0) < 0) == control && !(control && ((b.getInt(0) >>> 16) & 0x7FFF) == SrtConnection.KEEPALIVE)) return b;
        }
    }

    @After
    public void tearDown() {
        if (server != null) server.close();
    }

    @Test
    public void connectsSendsAndSendsAgainWhatWasLost() throws Exception {
        int port = listen();
        SrtConnection c = SrtConnection.open(SrtUrl.parse("srt://127.0.0.1:" + port + "?latency=250", "publish:cam/1", null), 3000);
        try {
            assertEquals("publish:cam/1", streamId);
            assertEquals(250, latency);
            assertEquals(777, c.peerSocket());

            c.send(new byte[]{1, 2, 3}, 0, 3);
            c.send(new byte[]{4, 5}, 0, 2);
            ByteBuffer a = next(false), b = next(false);
            int first = a.getInt(0);
            assertEquals(first + 1, b.getInt(0));
            assertEquals(777, a.getInt(12));
            // Solo, not sent again
            assertEquals(0xC0, (a.get(4) & 0xFF) & 0xC4);

            // Lost: the first again, marked
            control(SrtConnection.NAK, 0, first);
            ByteBuffer again = next(false);
            assertEquals(first, again.getInt(0));
            assertEquals(0x04, again.get(4) & 0x04);
            assertEquals(1, again.get(16));

            // A full ACK gets its number back
            control(SrtConnection.ACK, 42, first + 2, 0, 0, 0);
            ByteBuffer ackack = next(true);
            assertEquals(SrtConnection.ACKACK, (ackack.getInt(0) >>> 16) & 0x7FFF);
            assertEquals(42, ackack.getInt(4));

            // The server ends it
            control(SrtConnection.SHUTDOWN, 0, 0);
            long end = System.currentTimeMillis() + 3000;
            while (c.failure() == null && System.currentTimeMillis() < end) Thread.sleep(20);
            assertTrue(c.failure().contains("ended"));
        } finally {
            c.close();
        }
    }

    @Test
    public void aRefusalSaysWhy() throws Exception {
        refuse = 1000 + 3;
        int port = listen();
        try {
            SrtConnection.open(SrtUrl.parse("srt://127.0.0.1:" + port, "", null), 3000).close();
            fail("Connected though refused");
        } catch (java.io.IOException e) {
            assertEquals("Refused by the server (reason 3)", e.getMessage());
        }
    }

    @Test
    public void nobodyThereTimesOut() throws Exception {
        DatagramSocket quiet = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        try {
            SrtConnection.open(SrtUrl.parse("srt://127.0.0.1:" + quiet.getLocalPort(), "", null), 600).close();
            fail("Connected to nobody");
        } catch (java.io.IOException e) {
            assertEquals("No answer from the server", e.getMessage());
        } finally {
            quiet.close();
        }
    }
}
