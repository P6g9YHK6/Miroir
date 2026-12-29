package com.miroir.rtmp;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A minimal RTMP server for the tests, written apart from the client's own code: checks the
 * handshake, puts chunks back together, answers connect, createStream and publish, and keeps
 * every message it got.
 */
final class FakeServer implements AutoCloseable {
    static final class Msg {
        final int cs, type, streamId;
        final long timestamp;
        final byte[] payload;
        /** The chunk header formats it came in */
        final List<Integer> fmts;

        Msg(int cs, int type, int streamId, long timestamp, byte[] payload, List<Integer> fmts) {
            this.cs = cs;
            this.type = type;
            this.streamId = streamId;
            this.timestamp = timestamp;
            this.payload = payload;
            this.fmts = fmts;
        }

        List<Object> amf() throws IOException { return Amf0.read(payload, 0, payload.length); }

        String name() throws IOException { return (String) amf().get(0); }
    }

    /** What it does on publish: start, refuse, or say nothing */
    volatile String publishCode = "NetStream.Publish.Start";
    volatile boolean refuseConnect;
    /** Set before connect's answer: an acknowledgement window and a ping */
    volatile long window;
    volatile boolean ping;
    final ServerSocket server;
    final LinkedBlockingQueue<Msg> got = new LinkedBlockingQueue<>();
    final List<Msg> all = Collections.synchronizedList(new ArrayList<>());
    volatile String handshakeProblem;
    volatile int connections;
    private volatile Socket client;
    private final Thread thread;

    FakeServer() throws IOException {
        server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        thread = new Thread(this::serve, "Fake RTMP server");
        thread.setDaemon(true);
        thread.start();
    }

    int port() { return server.getLocalPort(); }

    String url() { return "rtmp://127.0.0.1:" + port() + "/live"; }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket s = server.accept()) {
                client = s;
                connections++;
                session(s);
            } catch (IOException ignored) {
            }
        }
    }

    /** Ends the current connection, as a server going away would. */
    void drop() throws IOException {
        Socket s = client;
        if (s != null) s.close();
    }

    @Override public void close() throws IOException { server.close(); drop(); }

    /** The next message of {@code type}, skipping others; fails after a few seconds. */
    Msg next(int type) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            Msg m = got.poll(end - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
            if (m != null && m.type == type) return m;
        }
        throw new AssertionError("No message of type " + type);
    }

    /** The next command named {@code name}. */
    Msg command(String name) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            Msg m = next(20);
            if (name.equals(m.name())) return m;
        }
        throw new AssertionError("No " + name);
    }

    // ---- One connection ------------------------------------------------------------------

    private static final class Partial {
        int type, length, streamId;
        long timestamp, delta;
        ByteArrayOutputStream data;
        List<Integer> fmts = new ArrayList<>();
    }

    private void session(Socket s) throws IOException {
        DataInputStream in = new DataInputStream(s.getInputStream());
        OutputStream out = s.getOutputStream();
        if (in.readUnsignedByte() != 3) handshakeProblem = "C0 isn't version 3";
        byte[] c1 = new byte[1536];
        in.readFully(c1);
        if (c1[4] != 0 || c1[5] != 0 || c1[6] != 0 || c1[7] != 0) handshakeProblem = "C1's zero field isn't zero";
        byte[] s1 = new byte[1536];
        new java.util.Random(7).nextBytes(s1);
        out.write(3);
        out.write(s1);
        // S2 echoes C1
        out.write(c1);
        out.flush();
        byte[] c2 = new byte[1536];
        in.readFully(c2);
        if (!Arrays.equals(c2, s1)) handshakeProblem = "C2 doesn't echo S1";

        int inChunk = 128;
        Map<Integer, Partial> parts = new HashMap<>();
        while (true) {
            int b = in.readUnsignedByte();
            int fmt = b >>> 6, cs = b & 0x3f;
            if (cs == 0) cs = 64 + in.readUnsignedByte();
            else if (cs == 1) cs = 64 + in.readUnsignedByte() + (in.readUnsignedByte() << 8);
            Partial p = parts.get(cs);
            if (p == null) {
                if (fmt != 0) throw new IOException("chunk stream " + cs + " starts with format " + fmt);
                p = new Partial();
                parts.put(cs, p);
            }
            long ts = 0;
            boolean ext = false;
            if (fmt <= 2) {
                ts = u24(in);
                if (fmt <= 1) {
                    p.length = (int) u24(in);
                    p.type = in.readUnsignedByte();
                    if (fmt == 0) p.streamId = Integer.reverseBytes(in.readInt());
                }
                if (ts == 0xffffff) { ts = in.readInt() & 0xffffffffL; ext = true; }
                if (fmt == 0) p.timestamp = ts; else { p.delta = ts; p.timestamp += ts; }
                p.data = new ByteArrayOutputStream();
                p.fmts = new ArrayList<>();
            } else {
                if (p.data == null) { p.timestamp += p.delta; p.data = new ByteArrayOutputStream(); p.fmts = new ArrayList<>(); }
                if (p.timestamp >= 0xffffff) {
                    long again = in.readInt() & 0xffffffffL;
                    if (again != p.timestamp) throw new IOException("extended timestamp not repeated");
                }
            }
            p.fmts.add(fmt);
            int n = Math.min(inChunk, p.length - p.data.size());
            byte[] chunk = new byte[n];
            in.readFully(chunk);
            p.data.write(chunk);
            if (p.data.size() < p.length) continue;
            Msg m = new Msg(cs, p.type, p.streamId, p.timestamp, p.data.toByteArray(), p.fmts);
            p.data = null;
            all.add(m);
            got.add(m);
            if (m.type == 1) inChunk = (int) (((m.payload[0] & 0x7f) << 24) | ((m.payload[1] & 0xff) << 16) | ((m.payload[2] & 0xff) << 8) | (m.payload[3] & 0xff));
            if (m.type == 20) answer(out, m);
        }
    }

    private void answer(OutputStream out, Msg m) throws IOException {
        List<Object> c = m.amf();
        String name = (String) c.get(0);
        double txn = (Double) c.get(1);
        if ("connect".equals(name)) {
            if (window > 0) send(out, 2, 5, 0, Chunks.u32(window));
            send(out, 2, 6, 0, new byte[]{0, 0x26, 0x25, (byte) 0xa0, 2});
            if (ping) send(out, 2, 4, 0, new byte[]{0, 6, 0, 0, 0x30, 0x39});
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("level", refuseConnect ? "error" : "status");
            info.put("code", refuseConnect ? "NetConnection.Connect.Rejected" : "NetConnection.Connect.Success");
            info.put("description", "Bad key " + "secret-key");
            send(out, 3, 20, 0, Amf0.write(refuseConnect ? "_error" : "_result", txn, null, info));
        } else if ("createStream".equals(name)) {
            send(out, 3, 20, 0, Amf0.write("_result", txn, null, 1.0));
        } else if ("publish".equals(name)) {
            if (publishCode == null) return;
            Map<String, Object> info = new LinkedHashMap<>();
            boolean ok = publishCode.endsWith("Start");
            info.put("level", ok ? "status" : "error");
            info.put("code", publishCode);
            info.put("description", "stream " + c.get(3));
            send(out, 5, 20, 1, Amf0.write("onStatus", 0.0, null, info));
        }
    }

    /** One message in 128-byte chunks, the default size, as servers send before changing it. */
    static void send(OutputStream out, int cs, int type, int streamId, byte[] p) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(cs);
        o.write(0); o.write(0); o.write(0);
        o.write(p.length >>> 16); o.write(p.length >>> 8); o.write(p.length);
        o.write(type);
        o.write(streamId); o.write(0); o.write(0); o.write(0);
        for (int i = 0; i < p.length; i += 128) {
            if (i > 0) o.write(0xc0 | cs);
            o.write(p, i, Math.min(128, p.length - i));
        }
        synchronized (out) {
            out.write(o.toByteArray());
            out.flush();
        }
    }

    private static long u24(DataInputStream in) throws IOException {
        return ((long) in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();
    }
}
