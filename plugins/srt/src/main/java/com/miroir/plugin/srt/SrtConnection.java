package com.miroir.plugin.srt;

import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * An SRT caller in live mode, without encryption: the handshake (induction, then conclusion
 * with the stream id and the latency), data packets, the answers the server waits for
 * (ACKACK) and the packets it says it lost, sent again.
 */
final class SrtConnection implements Closeable {
    static final int PAYLOAD = 1316, MTU = 1500, WINDOW = 8192;
    static final int HANDSHAKE = 0, KEEPALIVE = 1, ACK = 2, NAK = 3, SHUTDOWN = 5, ACKACK = 6;
    static final int INDUCTION = 1, CONCLUSION = -1, MAGIC = 0x4A17;
    /** HSREQ flags: timestamps for both ends, late packets dropped, NAKs repeated, retransmits marked */
    static final int FLAGS = 0x01 | 0x02 | 0x08 | 0x10 | 0x20;
    static final int VERSION = 0x010500;
    /** The packets kept for sending again: a few seconds at a high bitrate */
    private static final int KEPT = 8192;
    private static final long SILENT_MS = 5000;

    private final DatagramSocket socket;
    private final int mySocket, peerSocket;
    private final long startNs;
    private final byte[][] kept = new byte[KEPT][];
    private final int[] keptSeq = new int[KEPT];
    private int seq, msg = 1;
    private volatile long sent, lastHeardMs, lastSentMs;
    private volatile String failure;
    private final Thread reader;

    private SrtConnection(DatagramSocket socket, int mySocket, int peerSocket, int firstSeq, long startNs) {
        this.socket = socket;
        this.mySocket = mySocket;
        this.peerSocket = peerSocket;
        this.seq = firstSeq;
        this.startNs = startNs;
        lastHeardMs = lastSentMs = System.currentTimeMillis();
        reader = new Thread(this::read, "SRT in");
        reader.setDaemon(true);
        reader.start();
    }

    /** Connects, or throws why it couldn't within {@code timeoutMs}. */
    static SrtConnection open(SrtUrl to, int timeoutMs) throws IOException {
        InetAddress address = InetAddress.getByName(to.host);
        DatagramSocket s = new DatagramSocket();
        try {
            s.connect(new InetSocketAddress(address, to.port));
            SecureRandom random = new SecureRandom();
            int mine = random.nextInt() & 0x7FFFFFFF;
            if (mine == 0) mine = 1;
            int firstSeq = random.nextInt() & 0x7FFFFFFF;
            long start = System.nanoTime();
            long deadline = System.currentTimeMillis() + timeoutMs;
            byte[] in = new byte[MTU];

            // Induction: the server answers with a cookie
            byte[] induction = handshake(4, 0, 2, firstSeq, INDUCTION, mine, 0, address, null, 0);
            ByteBuffer answer = exchange(s, induction, in, deadline, CONCLUSION);
            int cookie = answer.getInt(16 + 28);
            if (answer.getInt(16) != 5 || (answer.getInt(16 + 4) & 0xFFFF) != MAGIC) throw new IOException("Not an SRT server (version 5)");

            // Conclusion: who it is, the stream id and the latency
            byte[] conclusion = handshake(5, 0, 1 | (to.streamId.isEmpty() ? 0 : 4), firstSeq, CONCLUSION, mine, cookie, address,
                to.streamId, to.latencyMs);
            ByteBuffer done = exchange(s, conclusion, in, deadline, INDUCTION);
            int type = done.getInt(16 + 20);
            if (type != CONCLUSION) {
                if (type >= 1000) throw new IOException("Refused by the server (reason " + (type - 1000) + ")");
                throw new IOException("Unexpected handshake answer " + type);
            }
            int peer = done.getInt(16 + 24);
            return new SrtConnection(s, mine, peer, firstSeq, start);
        } catch (IOException | RuntimeException e) {
            s.close();
            throw e;
        }
    }

    /** Sends a handshake until a handshake comes back, or the deadline; a late answer of type {@code skip} is left. */
    private static ByteBuffer exchange(DatagramSocket s, byte[] out, byte[] in, long deadline, int skip) throws IOException {
        while (true) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) throw new IOException("No answer from the server");
            s.send(new DatagramPacket(out, out.length));
            s.setSoTimeout((int) Math.min(250, left));
            try {
                DatagramPacket p = new DatagramPacket(in, in.length);
                s.receive(p);
                ByteBuffer b = ByteBuffer.wrap(in, 0, p.getLength());
                // A control packet, a handshake, with the whole handshake in it
                if (p.getLength() >= 16 + 48 && (b.getInt(0) >>> 16) == (0x8000 | HANDSHAKE) && b.getInt(16 + 20) != skip) return b;
            } catch (SocketTimeoutException e) {
                // Sent again
            }
        }
    }

    static byte[] handshake(int version, int encryption, int extension, int firstSeq, int type, int mySocket, int cookie,
                            InetAddress peer, String streamId, int latencyMs) {
        byte[] sid = streamId == null || streamId.isEmpty() ? null : streamId.getBytes(StandardCharsets.UTF_8);
        int sidWords = sid == null ? 0 : (sid.length + 3) / 4;
        boolean hsreq = (extension & 1) != 0 && version == 5;
        ByteBuffer b = ByteBuffer.allocate(16 + 48 + (hsreq ? 16 : 0) + (sid == null ? 0 : 4 + sidWords * 4));
        b.putInt(0x80000000 | (HANDSHAKE << 16));
        b.putInt(0);
        b.putInt(0);
        b.putInt(0);
        b.putInt(version);
        b.putInt((encryption << 16) | extension);
        b.putInt(firstSeq);
        b.putInt(MTU);
        b.putInt(WINDOW);
        b.putInt(type);
        b.putInt(mySocket);
        b.putInt(cookie);
        // The peer's address as libsrt writes it: IPv4's four bytes in reverse, in the first word
        byte[] ip = peer.getAddress();
        if (peer instanceof Inet4Address) {
            b.put(ip[3]).put(ip[2]).put(ip[1]).put(ip[0]);
            b.putInt(0).putInt(0).putInt(0);
        } else {
            for (int w = 0; w < 4; w++) for (int k = 3; k >= 0; k--) b.put(ip[w * 4 + k]);
        }
        if (hsreq) {
            b.putShort((short) 1).putShort((short) 3);
            b.putInt(VERSION);
            b.putInt(FLAGS);
            b.putShort((short) latencyMs).putShort((short) latencyMs);
        }
        if (sid != null) {
            b.putShort((short) 5).putShort((short) sidWords);
            byte[] padded = new byte[sidWords * 4];
            System.arraycopy(sid, 0, padded, 0, sid.length);
            // Each word's bytes in reverse, as libsrt sends the stream id
            for (int w = 0; w < sidWords; w++) for (int k = 3; k >= 0; k--) b.put(padded[w * 4 + k]);
        }
        return b.array();
    }

    /** One data packet of at most {@link #PAYLOAD} bytes. */
    synchronized void send(byte[] data, int off, int len) throws IOException {
        String f = failure;
        if (f != null) throw new IOException(f);
        byte[] p = new byte[16 + len];
        ByteBuffer b = ByteBuffer.wrap(p);
        b.putInt(seq & 0x7FFFFFFF);
        // Solo packet, not in order, not encrypted, not sent again
        b.putInt(0xC0000000 | (msg & 0x03FFFFFF));
        b.putInt(timestamp());
        b.putInt(peerSocket);
        System.arraycopy(data, off, p, 16, len);
        kept[seq % KEPT] = p;
        keptSeq[seq % KEPT] = seq;
        socket.send(new DatagramPacket(p, p.length));
        sent += p.length;
        lastSentMs = System.currentTimeMillis();
        seq = (seq + 1) & 0x7FFFFFFF;
        msg = (msg + 1) & 0x03FFFFFF;
        if (msg == 0) msg = 1;
    }

    /** A keepalive when nothing went out for a second. */
    void idle() throws IOException {
        String f = failure;
        if (f != null) throw new IOException(f);
        if (System.currentTimeMillis() - lastHeardMs > SILENT_MS) throw new IOException("The server stopped answering");
        if (System.currentTimeMillis() - lastSentMs >= 1000) control(KEEPALIVE, 0, null);
    }

    long sent() { return sent; }

    String failure() { return failure; }

    private int timestamp() { return (int) ((System.nanoTime() - startNs) / 1000); }

    private synchronized void control(int type, int info, byte[] cif) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(16 + (cif == null ? 0 : cif.length));
        b.putInt(0x80000000 | (type << 16));
        b.putInt(info);
        b.putInt(timestamp());
        b.putInt(peerSocket);
        if (cif != null) b.put(cif);
        socket.send(new DatagramPacket(b.array(), b.capacity()));
        lastSentMs = System.currentTimeMillis();
    }

    /** What the server sends back: ACKs, lost packets, keepalives, the end. */
    private void read() {
        byte[] in = new byte[MTU];
        try {
            socket.setSoTimeout(500);
        } catch (IOException e) {
            failure = "Socket: " + e.getMessage();
            return;
        }
        while (!socket.isClosed() && failure == null) {
            DatagramPacket p = new DatagramPacket(in, in.length);
            try {
                socket.receive(p);
            } catch (SocketTimeoutException e) {
                continue;
            } catch (IOException e) {
                if (!socket.isClosed()) failure = "Network: " + e.getMessage();
                return;
            }
            if (p.getLength() < 16) continue;
            lastHeardMs = System.currentTimeMillis();
            ByteBuffer b = ByteBuffer.wrap(in, 0, p.getLength());
            int first = b.getInt(0);
            if (first >= 0) continue;
            int type = (first >>> 16) & 0x7FFF;
            try {
                if (type == ACK) {
                    // A full ACK wants its number back, with 4 bytes of nothing as libsrt sends; a light one has none
                    int number = b.getInt(4);
                    if (p.getLength() > 16 + 4 && number != 0) control(ACKACK, number, new byte[4]);
                } else if (type == NAK) {
                    resend(b, p.getLength());
                } else if (type == SHUTDOWN) {
                    failure = "The server ended the connection";
                } else if (type == HANDSHAKE) {
                    // The server didn't get the conclusion's answer: it's connected already, nothing to do
                    continue;
                }
            } catch (IOException e) {
                failure = "Network: " + e.getMessage();
            }
        }
    }

    /** The loss list: single numbers, or ranges whose first has its top bit set. */
    private void resend(ByteBuffer b, int length) throws IOException {
        for (int i = 16; i + 4 <= length; i += 4) {
            int v = b.getInt(i);
            int from = v & 0x7FFFFFFF, to = from;
            if (v < 0 && i + 8 <= length) {
                i += 4;
                to = b.getInt(i) & 0x7FFFFFFF;
            }
            // At most the window: a list longer than what's kept is old
            int n = 0;
            for (int s = from; n < KEPT; s = (s + 1) & 0x7FFFFFFF, n++) {
                again(s);
                if (s == to) break;
            }
        }
    }

    private synchronized void again(int s) throws IOException {
        byte[] p = kept[s % KEPT];
        if (p == null || keptSeq[s % KEPT] != s) return;
        // Marked as sent again
        p[4] |= 0x04;
        socket.send(new DatagramPacket(p, p.length));
        sent += p.length;
    }

    /** Says goodbye to the server, then closes. */
    @Override
    public void close() {
        try {
            if (failure == null) control(SHUTDOWN, 0, new byte[4]);
        } catch (IOException ignored) {
            // Closing anyway
        }
        socket.close();
        reader.interrupt();
    }

    int peerSocket() { return peerSocket; }

    int mySocket() { return mySocket; }
}
