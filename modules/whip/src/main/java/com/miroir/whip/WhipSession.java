package com.miroir.whip;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * One WHIP session: the offer posted, ICE as the agent in control on one UDP socket, DTLS, then
 * SRTP until {@link #close}. Packets are told apart by their first byte (RFC 7983).
 */
final class WhipSession {
    /** What the session sends, and where it hears of keyframes asked for. */
    interface Media {
        /** Sends {@link Sender}'s packets until the session closes; on the caller's thread. */
        void run(Sender sender) throws IOException;

        void keyframe();

        /** RTCP from the server, decrypted, for the tracks' reports. */
        void rtcp(byte[] data, int length);
    }

    /** Where packets go once the session is up. */
    interface Sender {
        void rtp(byte[] packet, int length, boolean keep) throws IOException;

        void rtcp(byte[] packet, int length) throws IOException;

        boolean open();
    }

    static final int ICE_TIMEOUT_MS = 10_000, KEEPALIVE_MS = 2_500;
    /** Nothing heard for this long: the server is gone, sooner than consent's 30 s (RFC 7675) so it comes back sooner. */
    static final int SILENT_MS = 10_000;
    private static final int KEPT = 1024;

    private final SecureRandom random = new SecureRandom();
    private final String ufrag = token(8), pwd = token(24);
    private final long tieBreaker = random.nextLong();
    private final DatagramSocket socket;
    private final ArrayBlockingQueue<byte[]> dtlsIn = new ArrayBlockingQueue<>(64);
    private final Object iceLock = new Object();
    private volatile boolean closed;
    private volatile InetSocketAddress peer;
    /** The server's addresses that answered a check. */
    private final java.util.Set<InetSocketAddress> answered = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private volatile long lastHeard;
    private Sdp.Answer answer;
    private volatile Srtp out, in;
    private final byte[][] kept = new byte[KEPT][];
    private final int[] keptSeq = new int[KEPT];
    private volatile Media media;
    private Thread reader;
    /** The session's URL for DELETE. */
    volatile String location;

    /** Every byte sent, for the push's rate. */
    private final java.util.concurrent.atomic.AtomicLong sent;

    WhipSession(java.util.concurrent.atomic.AtomicLong sent) throws IOException {
        this.sent = sent;
        socket = new DatagramSocket();
        socket.setSendBufferSize(512 * 1024);
    }

    String ufrag() { return ufrag; }

    String pwd() { return pwd; }

    int port() { return socket.getLocalPort(); }

    InetSocketAddress peer() { return peer; }

    /** The phone's own addresses on the socket's port: host candidates. */
    List<InetSocketAddress> hostCandidates() {
        List<InetSocketAddress> list = new ArrayList<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLinkLocalAddress()) list.add(new InetSocketAddress(a, port()));
                }
            }
        } catch (IOException ignored) {
            // none: the server learns the address from the checks
        }
        return list;
    }

    /** The answer: starts reading the socket, then checks pairs until one answers. */
    void connect(Sdp.Answer a, Dtls dtls) throws IOException {
        answer = a;
        if (a.ufrag == null || a.pwd == null) throw new IOException("The answer has no ICE credentials");
        if (a.fingerprint == null) throw new IOException("The answer has no DTLS fingerprint");
        if (a.setup != null && a.setup.equals("active")) throw new IOException("The server wants to be the DTLS client");
        reader = new Thread(this::read, "WhipRead");
        reader.setDaemon(true);
        reader.start();
        ice();
        byte[] keys = dtls.handshake(link, a.fingerprint);
        try {
            Srtp[] s = Srtp.fromExport(keys, true);
            out = s[0];
            in = s[1];
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** Checks every candidate of the server's, nominating at once, until one answers (RFC 8445 7.2). */
    private void ice() throws IOException {
        List<InetSocketAddress> targets = new ArrayList<>();
        for (Sdp.Candidate c : answer.candidates) {
            try {
                InetAddress ip = InetAddress.getByName(c.host);
                if (ip instanceof Inet4Address) targets.add(new InetSocketAddress(ip, c.port));
            } catch (IOException ignored) {
                // a name that doesn't resolve
            }
        }
        if (targets.isEmpty()) throw new IOException("The answer has no IPv4 UDP candidate");
        long deadline = System.currentTimeMillis() + ICE_TIMEOUT_MS;
        int round = 0;
        synchronized (iceLock) {
            while (peer == null && !closed) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) throw new IOException("No answer to ICE checks from " + targets);
                for (InetSocketAddress t : targets) check(t, false);
                try {
                    // Faster at first: 50, 100, 200 ms, then every 400
                    iceLock.wait(Math.min(left, Math.min(400, 50L << Math.min(round++, 3))));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Stopped");
                }
            }
        }
        if (closed) throw new IOException("Stopped");
        lastHeard = System.currentTimeMillis();
        // Regular nomination (RFC 8445 8.1.1): the first pair that answered, checked again with USE-CANDIDATE
        check(peer, true);
    }

    private void check(InetSocketAddress to, boolean nominate) throws IOException {
        byte[] tx = new byte[12];
        random.nextBytes(tx);
        // Peer-reflexive type preference, as RFC 8445 5.1.2 says for the PRIORITY of a check
        long priority = (110L << 24) | (65535L << 8) | 255;
        byte[] m = Stun.request(tx, answer.ufrag + ":" + ufrag, answer.pwd, priority, tieBreaker, nominate);
        socket.send(new DatagramPacket(m, m.length, to));
    }

    private void read() {
        byte[] buf = new byte[2048];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        while (!closed) {
            try {
                p.setLength(buf.length);
                socket.receive(p);
            } catch (IOException e) {
                if (!closed) {
                    brokeOff = true;
                    closed = true;
                }
                return;
            }
            int n = p.getLength(), first = buf[0] & 0xff;
            InetSocketAddress from = (InetSocketAddress) p.getSocketAddress();
            if (Stun.is(buf, n)) {
                stun(buf, n, from);
            } else if (first >= 20 && first <= 63) {
                // The server may settle on another pair that answered: it decides where DTLS goes
                if (!from.equals(peer) && answered.contains(from)) peer = from;
                if (from.equals(peer)) dtlsIn.offer(Arrays.copyOf(buf, n));
            } else if (first >= 128 && first <= 191 && from.equals(peer)) {
                lastHeard = System.currentTimeMillis();
                srtcp(buf, n);
            }
        }
    }

    private void stun(byte[] b, int n, InetSocketAddress from) {
        int type = Stun.type(b);
        try {
            if (type == Stun.BINDING_REQUEST) {
                // The server's own checks: answered, signed with the phone's password
                if (!Stun.signed(b, n, pwd)) return;
                byte[] r = Stun.success(Stun.transaction(b), from, pwd);
                socket.send(new DatagramPacket(r, r.length, from));
                if (from.equals(peer)) lastHeard = System.currentTimeMillis();
            } else if (type == Stun.BINDING_SUCCESS) {
                if (!Stun.signed(b, n, answer.pwd)) return;
                lastHeard = System.currentTimeMillis();
                synchronized (iceLock) {
                    answered.add(from);
                    if (peer == null) {
                        peer = from;
                        iceLock.notifyAll();
                    }
                }
            }
        } catch (IOException ignored) {
            // the next check goes again
        }
    }

    private void srtcp(byte[] b, int n) {
        Srtp s = in;
        Media m = media;
        if (s == null || m == null) return;
        try {
            byte[] plain = s.unprotectRtcp(b, n);
            if (plain == null) return;
            m.rtcp(plain, plain.length);
            Rtcp.read(plain, plain.length, new Rtcp.Feedback() {
                @Override public void keyframe() { m.keyframe(); }
                @Override public void lost(int ssrc, int seq) { resend(seq); }
            });
        } catch (GeneralSecurityException ignored) {
            // a bad packet
        }
    }

    /** A video packet the server lost, sent again while it's still kept. */
    private void resend(int seq) {
        byte[] p;
        synchronized (kept) {
            int i = seq % KEPT;
            p = keptSeq[i] == seq ? kept[i] : null;
        }
        InetSocketAddress to = peer;
        if (p == null || to == null) return;
        try {
            socket.send(new DatagramPacket(p, p.length, to));
        } catch (IOException ignored) {
            // the reader notices a dead socket
        }
    }

    /** Sends {@code m}'s media until the session closes or the server goes quiet. */
    void stream(Media m) throws IOException {
        media = m;
        Thread keepalive = new Thread(this::keepalive, "WhipKeepalive");
        keepalive.setDaemon(true);
        keepalive.start();
        try {
            m.run(sender);
        } finally {
            close();
            keepalive.interrupt();
        }
    }

    /** Checks on the chosen pair now and then: they keep the server's consent (RFC 7675) and NAT bindings. */
    private void keepalive() {
        while (!closed) {
            try {
                Thread.sleep(KEEPALIVE_MS);
                InetSocketAddress to = peer;
                if (to != null) check(to, false);
                if (System.currentTimeMillis() - lastHeard > SILENT_MS) {
                    failure = "The server stopped answering";
                    close();
                }
            } catch (InterruptedException e) {
                return;
            } catch (IOException ignored) {
                // tried again in a moment
            }
        }
    }

    /** Why the session ended by itself, or null. */
    volatile String failure;

    private final Sender sender = new Sender() {
        @Override public void rtp(byte[] packet, int length, boolean keep) throws IOException {
            Srtp s = out;
            InetSocketAddress to = peer;
            if (s == null || to == null || closed) throw new IOException("Session closed");
            byte[] p;
            try {
                p = s.protectRtp(packet, length);
            } catch (GeneralSecurityException e) {
                throw new IOException(e);
            }
            if (keep) {
                int seq = (packet[2] & 0xff) << 8 | (packet[3] & 0xff);
                synchronized (kept) {
                    kept[seq % KEPT] = p;
                    keptSeq[seq % KEPT] = seq;
                }
            }
            socket.send(new DatagramPacket(p, p.length, to));
            sent.addAndGet(p.length);
        }

        @Override public void rtcp(byte[] packet, int length) throws IOException {
            Srtp s = out;
            InetSocketAddress to = peer;
            if (s == null || to == null || closed) throw new IOException("Session closed");
            try {
                byte[] p = s.protectRtcp(packet, length);
                socket.send(new DatagramPacket(p, p.length, to));
            } catch (GeneralSecurityException e) {
                throw new IOException(e);
            }
        }

        @Override public boolean open() { return !closed; }
    };

    private final Dtls.Link link = new Dtls.Link() {
        @Override public void send(byte[] data, int offset, int length) throws IOException {
            InetSocketAddress to = peer;
            if (to == null || closed) throw new IOException("Session closed");
            socket.send(new DatagramPacket(data, offset, length, to));
        }

        @Override public int receive(byte[] buf, int offset, int length, int waitMs) throws IOException {
            if (closed) throw new SocketTimeoutException("Session closed");
            try {
                byte[] d = dtlsIn.poll(waitMs, TimeUnit.MILLISECONDS);
                if (d == null) return -1;
                int n = Math.min(length, d.length);
                System.arraycopy(d, 0, buf, offset, n);
                return n;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Stopped");
            }
        }

        // Under a 1500-byte link with IPv4 and UDP headers
        @Override public int mtu() { return 1200; }
    };

    private volatile boolean brokeOff;

    /** The socket failed under it, rather than {@link #close} ending it. */
    boolean closedByItself() { return brokeOff; }

    void close() {
        closed = true;
        synchronized (iceLock) { iceLock.notifyAll(); }
        socket.close();
    }

    private String token(int length) {
        String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder s = new StringBuilder(length);
        for (int i = 0; i < length; i++) s.append(chars.charAt(random.nextInt(chars.length())));
        return s.toString();
    }
}
