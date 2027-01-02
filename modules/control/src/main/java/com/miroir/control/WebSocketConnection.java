package com.miroir.control;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** The server side of one WebSocket (RFC 6455), text messages only. */
final class WebSocketConnection {

    static final int MAX_MESSAGE = 64 * 1024;

    private static final int TEXT = 1, BINARY = 2, CLOSE = 8, PING = 9, PONG = 10;

    private final InputStream in;
    private final OutputStream out;
    private boolean pinged;

    WebSocketConnection(InputStream in, OutputStream out) {
        this.in = in;
        this.out = out;
    }

    /** The Sec-WebSocket-Accept answer to a client's Sec-WebSocket-Key. */
    static String acceptKey(String key) {
        try {
            byte[] sha = MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
            return Base64.encodeToString(sha, Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The next text message, or null once the client closes. Answers pings on the way, and sends
     * one when the socket's read timeout passes in silence; a second one in a row ends it.
     */
    String read() throws IOException {
        ByteArrayOutputStream message = null;
        while (true) {
            int b0 = firstByte(), b1 = readByte();
            boolean fin = (b0 & 0x80) != 0;
            int op = b0 & 0x0f;
            if ((b0 & 0x70) != 0) throw new IOException("Unexpected WebSocket extension bits");
            if ((b1 & 0x80) == 0) throw new IOException("Unmasked WebSocket frame");
            long len = b1 & 0x7f;
            if (len == 126) len = readNumber(2);
            else if (len == 127) len = readNumber(8);
            boolean control = op >= 8;
            if (control && (!fin || len > 125)) throw new IOException("Bad WebSocket control frame");
            int before = message != null ? message.size() : 0;
            if (len < 0 || len > MAX_MESSAGE - (control ? 0 : before)) throw new IOException("WebSocket message too long");
            byte[] mask = readFully(4);
            byte[] data = readFully((int) len);
            for (int i = 0; i < data.length; i++) data[i] ^= mask[i & 3];

            if (op == CLOSE) {
                try { send(CLOSE, data); } catch (IOException ignored) {}
                return null;
            }
            if (op == PING) { send(PONG, data); continue; }
            if (op == PONG) continue;
            if (op == BINARY || (op == TEXT) == (message != null) || op > TEXT) {
                throw new IOException("Unexpected WebSocket frame " + op);
            }
            if (message == null) message = new ByteArrayOutputStream(data.length);
            message.write(data);
            if (fin) return message.toString("UTF-8");
        }
    }

    void send(String text) throws IOException { send(TEXT, text.getBytes(StandardCharsets.UTF_8)); }

    private void send(int op, byte[] data) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(data.length + 10);
        frame.write(0x80 | op);
        if (data.length < 126) {
            frame.write(data.length);
        } else if (data.length <= 0xffff) {
            frame.write(126);
            frame.write(data.length >> 8);
            frame.write(data.length);
        } else {
            frame.write(127);
            for (int i = 7; i >= 0; i--) frame.write((int) ((long) data.length >> 8 * i));
        }
        frame.write(data);
        synchronized (out) {
            out.write(frame.toByteArray());
            out.flush();
        }
    }

    private int firstByte() throws IOException {
        while (true) {
            try {
                int b = readByte();
                pinged = false;
                return b;
            } catch (SocketTimeoutException e) {
                if (pinged) throw e;
                pinged = true;
                send(PING, new byte[0]);
            }
        }
    }

    private int readByte() throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private long readNumber(int bytes) throws IOException {
        long n = 0;
        for (int i = 0; i < bytes; i++) n = n << 8 | readByte();
        return n;
    }

    private byte[] readFully(int len) throws IOException {
        byte[] b = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(b, off, len - off);
            if (n < 0) throw new EOFException();
            off += n;
        }
        return b;
    }
}
