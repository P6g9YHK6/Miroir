package com.miroir.rtmp;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;

/**
 * RTMP below the commands: the handshake, messages cut into chunks and put back together, and
 * the protocol's own control messages (chunk size, acknowledgements, pings) answered.
 */
final class Chunks {
    static final int HANDSHAKE = 1536;
    static final int SET_CHUNK_SIZE = 1, ABORT = 2, ACK = 3, USER_CONTROL = 4, WINDOW_ACK = 5, PEER_BANDWIDTH = 6,
        AUDIO = 8, VIDEO = 9, DATA_AMF3 = 15, COMMAND_AMF3 = 17, DATA = 18, COMMAND = 20;
    /** The chunk streams it sends on: protocol control, commands, audio, data, video, the stream's commands */
    static final int CS_CONTROL = 2, CS_COMMAND = 3, CS_AUDIO = 4, CS_DATA = 5, CS_VIDEO = 6, CS_STREAM = 8;
    /** Its own chunk size: a frame in a few chunks, as OBS and FFmpeg send */
    static final int OUT_CHUNK = 4096;
    private static final int MAX_MESSAGE = 16 << 20;

    /** One whole message. */
    static final class Message {
        final int type, streamId;
        final long timestamp;
        final byte[] payload;

        Message(int type, int streamId, long timestamp, byte[] payload) {
            this.type = type;
            this.streamId = streamId;
            this.timestamp = timestamp;
            this.payload = payload;
        }
    }

    private static final class Incoming {
        int length, type, streamId;
        long timestamp, delta;
        boolean extended;
        byte[] data;
        int filled;
    }

    private final InputStream in;
    private final OutputStream out;
    private final Map<Integer, Incoming> incoming = new HashMap<>();
    private int inChunk = 128, outChunk = 128;
    /** Bytes read, and when the last acknowledgement was sent; the window the server asked for */
    private long received, acked, window = 2_500_000;
    private long sent;

    /** {@code out} should be buffered: a message goes out in one flush. */
    Chunks(InputStream in, OutputStream out) {
        this.in = in;
        this.out = out;
    }

    // ---- Handshake -----------------------------------------------------------------------

    /** C0 and C1, then S0 to S2 read and C2 sent: the simple handshake, which servers take from publishers. */
    void handshake() throws IOException {
        byte[] c1 = new byte[HANDSHAKE];
        new SecureRandom().nextBytes(c1);
        // Time 0, then four zero bytes: no digest, so no complex handshake
        for (int i = 0; i < 8; i++) c1[i] = 0;
        synchronized (out) {
            out.write(3);
            out.write(c1);
            out.flush();
        }
        int s0 = in.read();
        if (s0 < 0) throw new EOFException("Closed during the handshake");
        if (s0 != 3) throw new IOException("Not an RTMP server (version " + s0 + ")");
        byte[] s1 = readFully(HANDSHAKE);
        // C2 echoes S1
        synchronized (out) {
            out.write(s1);
            out.flush();
        }
        readFully(HANDSHAKE);
    }

    private byte[] readFully(int n) throws IOException {
        byte[] b = new byte[n];
        for (int got = 0; got < n; ) {
            int r = in.read(b, got, n - got);
            if (r < 0) throw new EOFException("Closed by the server");
            got += r;
        }
        return b;
    }

    // ---- Sending -------------------------------------------------------------------------

    /** Its chunks from now on are {@code size} bytes, told to the server first. */
    void setChunkSize(int size) throws IOException {
        send(CS_CONTROL, SET_CHUNK_SIZE, 0, 0, u32(size), 0, 4, true);
        outChunk = size;
    }

    void send(int cs, int type, int streamId, long timestamp, byte[] payload, boolean flush) throws IOException {
        send(cs, type, streamId, timestamp, payload, 0, payload.length, flush);
    }

    /** One message, each of its chunks after the first with a type 3 header. */
    void send(int cs, int type, int streamId, long timestamp, byte[] payload, int off, int len, boolean flush) throws IOException {
        long ts = timestamp & 0xffffffffL;
        boolean ext = ts >= 0xffffff;
        synchronized (out) {
            basicHeader(0, cs);
            u24(ext ? 0xffffff : ts);
            u24(len);
            out.write(type);
            // The message stream id is little-endian
            out.write(streamId);
            out.write(streamId >>> 8);
            out.write(streamId >>> 16);
            out.write(streamId >>> 24);
            if (ext) out.write(u32(ts));
            int n = 0, header = 12 + (cs >= 64 ? cs >= 320 ? 2 : 1 : 0) + (ext ? 4 : 0);
            while (true) {
                int c = Math.min(outChunk, len - n);
                out.write(payload, off + n, c);
                n += c;
                sent += header + c;
                if (n >= len) break;
                basicHeader(3, cs);
                header = 1 + (cs >= 64 ? cs >= 320 ? 2 : 1 : 0);
                if (ext) {
                    out.write(u32(ts));
                    header += 4;
                }
            }
            if (flush) out.flush();
        }
    }

    void flush() throws IOException {
        synchronized (out) { out.flush(); }
    }

    /** Bytes sent since the handshake */
    long sent() {
        synchronized (out) { return sent; }
    }

    private void basicHeader(int fmt, int cs) throws IOException {
        if (cs < 64) {
            out.write((fmt << 6) | cs);
        } else if (cs < 320) {
            out.write(fmt << 6);
            out.write(cs - 64);
        } else {
            out.write((fmt << 6) | 1);
            out.write((cs - 64) & 0xff);
            out.write((cs - 64) >>> 8);
        }
    }

    private void u24(long v) throws IOException {
        out.write((int) (v >>> 16));
        out.write((int) (v >>> 8));
        out.write((int) v);
    }

    static byte[] u32(long v) {
        return new byte[]{(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v};
    }

    // ---- Receiving -----------------------------------------------------------------------

    private int read() throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException("Closed by the server");
        received++;
        return b;
    }

    private long readN(int n) throws IOException {
        long v = 0;
        for (int i = 0; i < n; i++) v = (v << 8) | read();
        return v;
    }

    /**
     * The next whole message. Control messages are taken in here, answered when asked, and
     * returned too; acknowledgements go out as the server's window fills.
     */
    Message next() throws IOException {
        while (true) {
            int b = read();
            int fmt = b >>> 6, cs = b & 0x3f;
            if (cs == 0) cs = 64 + read();
            else if (cs == 1) cs = 64 + read() + (read() << 8);
            Incoming c = incoming.get(cs);
            if (c == null) {
                if (fmt != 0) throw new IOException("Chunk stream " + cs + " starts without a full header");
                c = new Incoming();
                incoming.put(cs, c);
            }
            long ts = 0;
            if (fmt <= 2) {
                ts = readN(3);
                if (fmt <= 1) {
                    // A new message: one cut off before its end is dropped, as its length no longer holds
                    c.data = null;
                    c.length = (int) readN(3);
                    c.type = read();
                    if (fmt == 0) c.streamId = read() | (read() << 8) | (read() << 16) | (read() << 24);
                }
                c.extended = ts == 0xffffff;
                if (c.extended) ts = readN(4);
            } else if (c.extended) {
                // Repeated on every chunk while the timestamp is extended
                readN(4);
            }
            if (c.data == null) {
                if (fmt == 0) c.timestamp = ts;
                else if (fmt == 3) c.timestamp += c.delta;
                else { c.delta = ts; c.timestamp += ts; }
                if (c.length < 0 || c.length > MAX_MESSAGE) throw new IOException("Message of " + c.length + " bytes");
                c.data = new byte[c.length];
                c.filled = 0;
            }
            int n = Math.min(inChunk, c.length - c.filled);
            for (int got = 0; got < n; ) {
                int r = in.read(c.data, c.filled + got, n - got);
                if (r < 0) throw new EOFException("Closed by the server");
                got += r;
                received += r;
            }
            c.filled += n;
            acknowledge();
            if (c.filled < c.length) continue;
            Message m = new Message(c.type, c.streamId, c.timestamp, c.data);
            c.data = null;
            control(m);
            return m;
        }
    }

    private void acknowledge() throws IOException {
        if (received - acked < window) return;
        acked = received;
        send(CS_CONTROL, ACK, 0, 0, u32(received), true);
    }

    private static long u32(byte[] b, int at) {
        return ((b[at] & 0xffL) << 24) | ((b[at + 1] & 0xff) << 16) | ((b[at + 2] & 0xff) << 8) | (b[at + 3] & 0xff);
    }

    private void control(Message m) throws IOException {
        byte[] p = m.payload;
        switch (m.type) {
            case SET_CHUNK_SIZE:
                if (p.length < 4) break;
                long size = u32(p, 0) & 0x7fffffff;
                if (size < 1 || size > MAX_MESSAGE) throw new IOException("Chunk size " + size);
                inChunk = (int) size;
                break;
            case ABORT:
                if (p.length < 4) break;
                Incoming c = incoming.get((int) u32(p, 0));
                if (c != null) c.data = null;
                break;
            case WINDOW_ACK:
                if (p.length >= 4) window = Math.max(1, u32(p, 0));
                break;
            case PEER_BANDWIDTH:
                // Answered with the same window, as Flash did
                if (p.length >= 4) send(CS_CONTROL, WINDOW_ACK, 0, 0, u32(u32(p, 0)), true);
                break;
            case USER_CONTROL:
                // A ping request gets its timestamp back
                if (p.length >= 6 && p[0] == 0 && p[1] == 6) {
                    send(CS_CONTROL, USER_CONTROL, 0, 0, new byte[]{0, 7, p[2], p[3], p[4], p[5]}, true);
                }
                break;
            default:
                break;
        }
    }
}
