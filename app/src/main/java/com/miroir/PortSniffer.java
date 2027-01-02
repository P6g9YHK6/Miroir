package com.miroir;

import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.ByteArrayInputStream;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Tells what a new connection on the web port speaks from its first bytes: TLS (HTTPS), RTSP,
 * or plain HTTP. That way RTSP needs no port of its own, with HTTPS on or off.
 *
 * On the phone it peeks ({@code MSG_PEEK}), so nothing is read and each handler gets the
 * connection untouched. Where peeking isn't possible (unit tests on a computer) it reads, and
 * hands the bytes back through {@link Replayed}.
 */
final class PortSniffer {

    enum Kind { TLS, RTSP, HTTP }

    static final class Result {
        final Kind kind;
        /** The connection to use from now on: the same one, or one that gives the looked-at bytes back. */
        final Socket socket;
        /** What was read to tell, empty when peeking. */
        final byte[] consumed;
        Result(Kind kind, Socket socket, byte[] consumed) { this.kind = kind; this.socket = socket; this.consumed = consumed; }
    }

    /** Enough for any RTSP request line the server answers. */
    private static final int LOOK = 512;
    private static final Set<String> RTSP_METHODS = new HashSet<>(Arrays.asList(
        "OPTIONS", "DESCRIBE", "SETUP", "PLAY", "PAUSE", "TEARDOWN", "GET_PARAMETER", "SET_PARAMETER", "ANNOUNCE", "RECORD"));

    private PortSniffer() {}

    /**
     * What {@code head} (the first {@code n} bytes) is, or null if more bytes are needed. Only
     * OPTIONS is in both HTTP and RTSP, so only it waits for the end of the line.
     */
    static Kind classify(byte[] head, int n) {
        if (n <= 0) return null;
        if (head[0] == 0x16) return Kind.TLS;
        int space = -1, lineEnd = -1;
        for (int i = 0; i < n; i++) {
            byte b = head[i];
            if (b == ' ' && space < 0) space = i;
            if (b == '\r' || b == '\n') { lineEnd = i; break; }
            // A method is capitals and underscores: anything else first is HTTP or rubbish, for HTTP to answer
            if (space < 0 && !((b >= 'A' && b <= 'Z') || b == '_')) return Kind.HTTP;
        }
        if (space < 0) return n >= 16 || lineEnd >= 0 ? Kind.HTTP : null;
        String method = new String(head, 0, space, StandardCharsets.US_ASCII);
        if (!RTSP_METHODS.contains(method)) return Kind.HTTP;
        if (lineEnd < 0) return n >= LOOK ? Kind.HTTP : null;
        String line = new String(head, 0, lineEnd, StandardCharsets.US_ASCII).trim();
        return line.endsWith(" RTSP/1.0") || line.endsWith(" RTSP/2.0") ? Kind.RTSP : Kind.HTTP;
    }

    /** Waits up to {@code timeoutMs} for enough of the connection to tell. Silence counts as HTTP. */
    static Result sniff(Socket socket, int timeoutMs) throws IOException {
        try {
            Kind k = peek(socket, timeoutMs);
            return new Result(k, socket, new byte[0]);
        } catch (IOException e) {
            throw e;
        } catch (Throwable notHere) {
            // No peeking on this system (a computer's JVM): read instead
            return read(socket, timeoutMs);
        }
    }

    private static Kind peek(Socket socket, int timeoutMs) throws Exception {
        // Before Android 10, fromSocket() wraps the socket's own descriptor instead of a copy, and
        // closing it closes the connection; left open, the garbage collector closes it later. The
        // socket hands over its descriptor there (11, to stay clear of the edge). Reading instead
        // isn't an option: TLS on those versions works on the descriptor, not on what was read.
        ParcelFileDescriptor pfd = Build.VERSION.SDK_INT < Build.VERSION_CODES.R ? null
            : ParcelFileDescriptor.fromSocket(socket);
        try {
            FileDescriptor fd = pfd != null ? pfd.getFileDescriptor()
                : (FileDescriptor) Socket.class.getMethod("getFileDescriptor$").invoke(socket);
            if (fd == null || !fd.valid()) throw new IllegalStateException("no descriptor");
            byte[] buf = new byte[LOOK];
            long deadline = System.currentTimeMillis() + timeoutMs;
            int last = -1;
            while (true) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) return Kind.HTTP;
                StructPollfd p = new StructPollfd();
                p.fd = fd;
                p.events = (short) OsConstants.POLLIN;
                if (Os.poll(new StructPollfd[]{p}, (int) Math.min(left, 100)) == 0) continue;
                int n = Os.recvfrom(fd, buf, 0, buf.length, OsConstants.MSG_PEEK, null);
                if (n <= 0) return Kind.HTTP; // closed: HTTP's reader sees the end and gives up
                Kind k = classify(buf, n);
                if (k != null) return k;
                // Readable but nothing new: the rest of the line is on its way
                if (n == last) Thread.sleep(5);
                last = n;
            }
        } finally {
            if (pfd != null) pfd.close();
        }
    }

    private static Result read(Socket socket, int timeoutMs) throws IOException {
        int before = socket.getSoTimeout();
        socket.setSoTimeout(timeoutMs);
        byte[] buf = new byte[LOOK];
        int n = 0;
        Kind k = null;
        try {
            InputStream in = socket.getInputStream();
            while (k == null && n < buf.length) {
                int r = in.read(buf, n, buf.length - n);
                if (r < 0) break;
                n += r;
                k = classify(buf, n);
            }
        } catch (SocketTimeoutException e) {
            // Silence: let HTTP have it
        } finally {
            if (!socket.isClosed()) socket.setSoTimeout(before);
        }
        byte[] consumed = Arrays.copyOf(buf, n);
        return new Result(k != null ? k : Kind.HTTP, new Replayed(socket, consumed), consumed);
    }

    /**
     * A connection whose first bytes were already read: reading starts with them again.
     * Everything else goes to the real connection.
     */
    static final class Replayed extends Socket {
        final Socket real;
        private final InputStream in;

        Replayed(Socket real, byte[] consumed) throws IOException {
            this.real = real;
            this.in = new SequenceInputStream(new ByteArrayInputStream(consumed), real.getInputStream());
        }

        @Override public InputStream getInputStream() { return in; }
        @Override public OutputStream getOutputStream() throws IOException { return real.getOutputStream(); }
        @Override public synchronized void close() throws IOException { real.close(); }
        @Override public boolean isClosed() { return real.isClosed(); }
        @Override public boolean isConnected() { return real.isConnected(); }
        @Override public boolean isInputShutdown() { return real.isInputShutdown(); }
        @Override public boolean isOutputShutdown() { return real.isOutputShutdown(); }
        @Override public void shutdownInput() throws IOException { real.shutdownInput(); }
        @Override public void shutdownOutput() throws IOException { real.shutdownOutput(); }
        @Override public InetAddress getInetAddress() { return real.getInetAddress(); }
        @Override public InetAddress getLocalAddress() { return real.getLocalAddress(); }
        @Override public int getPort() { return real.getPort(); }
        @Override public int getLocalPort() { return real.getLocalPort(); }
        @Override public SocketAddress getRemoteSocketAddress() { return real.getRemoteSocketAddress(); }
        @Override public SocketAddress getLocalSocketAddress() { return real.getLocalSocketAddress(); }
        @Override public synchronized void setSoTimeout(int timeout) throws SocketException { real.setSoTimeout(timeout); }
        @Override public synchronized int getSoTimeout() throws SocketException { return real.getSoTimeout(); }
        @Override public void setTcpNoDelay(boolean on) throws SocketException { real.setTcpNoDelay(on); }
        @Override public boolean getTcpNoDelay() throws SocketException { return real.getTcpNoDelay(); }
        @Override public void setKeepAlive(boolean on) throws SocketException { real.setKeepAlive(on); }
        @Override public String toString() { return real.toString(); }
    }
}
