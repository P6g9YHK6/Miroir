package com.miroir.rtmp;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * One publishing connection to an RTMP server: connect, releaseStream, FCPublish, createStream
 * and publish, then the stream's messages. A thread of its own reads what the server sends.
 */
final class RtmpSession implements Closeable {
    /** Waiting for the server's answers, and for a write to get through */
    static final int TIMEOUT_MS = 10_000;

    /** Where TLS connections come from: the system's own, or a test's. */
    static volatile SSLSocketFactory tls;

    private final RtmpUrl url;
    private boolean hevc;
    private final Socket socket;
    private final Chunks chunks;
    private final Clock in;
    private int streamId;
    private volatile String failure;
    private volatile boolean closed;
    private volatile long writingSince;
    private Thread reader;

    /** Read timeouts become a look at the clock: the reader keeps its place in a message */
    private final class Clock extends FilterInputStream {
        volatile long deadline;

        Clock(InputStream in) { super(in); }

        private void tick() throws IOException {
            long now = System.currentTimeMillis();
            if (closed) throw new IOException("Closed");
            if (deadline > 0 && now > deadline) throw new SocketTimeoutException("No answer from the server");
            long w = writingSince;
            if (w > 0 && now - w > TIMEOUT_MS) {
                failure = "The server stopped taking the stream";
                close();
                throw new IOException(failure);
            }
        }

        @Override public int read() throws IOException {
            while (true) {
                try { return super.read(); } catch (SocketTimeoutException e) { tick(); }
            }
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            while (true) {
                try { return super.read(b, off, len); } catch (SocketTimeoutException e) { tick(); }
            }
        }
    }

    private RtmpSession(RtmpUrl url, Socket socket) throws IOException {
        this.url = url;
        this.socket = socket;
        socket.setSoTimeout(500);
        socket.setTcpNoDelay(true);
        in = new Clock(socket.getInputStream());
        chunks = new Chunks(in, new BufferedOutputStream(socket.getOutputStream(), 64 * 1024));
    }

    /** Connected and publishing, or the reason it isn't. */
    static RtmpSession open(RtmpUrl url) throws IOException { return open(url, false); }

    /** {@code hevc}: the connect names enhanced RTMP's hvc1, as servers that take H.265 expect. */
    static RtmpSession open(RtmpUrl url, boolean hevc) throws IOException {
        Socket raw = new Socket();
        RtmpSession s = null;
        try {
            raw.connect(new InetSocketAddress(url.host, url.port), TIMEOUT_MS);
            Socket socket = raw;
            if (url.tls) {
                SSLSocketFactory f = tls != null ? tls : (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket ssl = (SSLSocket) f.createSocket(raw, url.host, url.port, true);
                ssl.setSoTimeout(TIMEOUT_MS);
                ssl.startHandshake();
                // A plain SSLSocket takes any name: checked here as HTTPS does
                if (tls == null && !HttpsURLConnection.getDefaultHostnameVerifier().verify(url.host, ssl.getSession())) {
                    throw new IOException("The server's certificate isn't for " + url.host);
                }
                socket = ssl;
            }
            s = new RtmpSession(url, socket);
            s.hevc = hevc;
            s.publish();
            return s;
        } catch (IOException | RuntimeException e) {
            if (s != null) s.close();
            else try { raw.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    private void publish() throws IOException {
        in.deadline = System.currentTimeMillis() + TIMEOUT_MS;
        chunks.handshake();
        chunks.setChunkSize(Chunks.OUT_CHUNK);
        Map<String, Object> connect = new LinkedHashMap<>();
        connect.put("app", url.app);
        connect.put("type", "nonprivate");
        connect.put("flashVer", "FMLE/3.0 (compatible; Miroir)");
        connect.put("tcUrl", url.tcUrl());
        if (hevc) connect.put("fourCcList", java.util.Collections.singletonList("hvc1"));
        command(0, "connect", 1, connect);
        answer(1, "connect");
        command(0, "releaseStream", 2, null, url.key);
        command(0, "FCPublish", 3, null, url.key);
        command(0, "createStream", 4, (Object) null);
        List<Object> created = answer(4, "createStream");
        streamId = created.size() > 3 && created.get(3) instanceof Double ? (int) (double) (Double) created.get(3) : 1;
        chunks.send(Chunks.CS_STREAM, Chunks.COMMAND, streamId, 0, Amf0.write("publish", 5.0, null, url.key, "live"), true);
        while (true) {
            Chunks.Message m = chunks.next();
            List<Object> c = command(m);
            if (c == null || !"onStatus".equals(c.get(0))) continue;
            String code = status(c, "code");
            if ("NetStream.Publish.Start".equals(code)) break;
            if ("error".equals(status(c, "level")) || code.contains("Failed") || code.contains("BadName") || code.contains("Rejected")) {
                throw new IOException("Publishing refused: " + said(c));
            }
        }
        in.deadline = 0;
        reader = new Thread(this::read, "RTMP reader");
        reader.setDaemon(true);
        reader.start();
    }

    private void command(int stream, String name, double txn, Object... args) throws IOException {
        Object[] all = new Object[args.length + 2];
        all[0] = name;
        all[1] = txn;
        System.arraycopy(args, 0, all, 2, args.length);
        chunks.send(Chunks.CS_COMMAND, Chunks.COMMAND, stream, 0, Amf0.write(all), true);
    }

    /** The _result of transaction {@code txn}; an _error throws. */
    private List<Object> answer(int txn, String what) throws IOException {
        while (true) {
            List<Object> c = command(chunks.next());
            if (c == null || c.size() < 2 || !(c.get(1) instanceof Double) || (Double) c.get(1) != txn) continue;
            if ("_result".equals(c.get(0))) return c;
            if ("_error".equals(c.get(0))) throw new IOException("The server refused " + what + ": " + said(c));
        }
    }

    /** A command's values, null for other messages. */
    private static List<Object> command(Chunks.Message m) throws IOException {
        if (m.type == Chunks.COMMAND) return nonEmpty(Amf0.read(m.payload, 0, m.payload.length));
        if (m.type == Chunks.COMMAND_AMF3 && m.payload.length > 0) return nonEmpty(Amf0.read(m.payload, 1, m.payload.length));
        return null;
    }

    private static List<Object> nonEmpty(List<Object> l) { return l.isEmpty() || !(l.get(0) instanceof String) ? null : l; }

    @SuppressWarnings("unchecked")
    private static String status(List<Object> c, String field) {
        for (Object o : c) if (o instanceof Map && ((Map<String, Object>) o).get(field) instanceof String) return (String) ((Map<String, Object>) o).get(field);
        return "";
    }

    /** What the server said, without the stream key, which some servers repeat. */
    private String said(List<Object> c) {
        String d = status(c, "description");
        String s = status(c, "code") + (d.isEmpty() ? "" : " (" + d + ")");
        if (s.isEmpty()) s = "no reason given";
        return url.key.isEmpty() ? s : s.replace(url.key, "…");
    }

    /** Pings and acknowledgements answered, and a stop from the server noticed. */
    private void read() {
        try {
            while (!closed) {
                List<Object> c = command(chunks.next());
                if (c == null || !"onStatus".equals(c.get(0))) continue;
                if ("error".equals(status(c, "level")) || status(c, "code").contains("UnpublishNotify")) {
                    failure = "The server ended the stream: " + said(c);
                    break;
                }
            }
        } catch (IOException e) {
            if (failure == null && !closed) failure = e.getMessage() != null ? "Connection lost: " + e.getMessage() : "Connection lost";
        }
        if (failure == null && !closed) failure = "Connection lost";
        close();
    }

    /** Why the connection ended, null while it's up. */
    String failure() { return closed && failure == null ? "Closed" : failure; }

    long sent() { return chunks.sent(); }

    void metadata(byte[] body) throws IOException { send(Chunks.CS_DATA, Chunks.DATA, 0, body); }

    void video(long ms, byte[] body) throws IOException { send(Chunks.CS_VIDEO, Chunks.VIDEO, ms, body); }

    void audio(long ms, byte[] body) throws IOException { send(Chunks.CS_AUDIO, Chunks.AUDIO, ms, body); }

    private void send(int cs, int type, long ms, byte[] body) throws IOException {
        if (closed) throw new IOException(failure());
        writingSince = System.currentTimeMillis();
        try {
            chunks.send(cs, type, streamId, ms, body, true);
        } catch (IOException e) {
            if (failure == null) failure = "Connection lost: " + e.getMessage();
            close();
            throw new IOException(failure);
        } finally {
            writingSince = 0;
        }
    }

    /** Ends the stream politely if it can, then the connection. */
    void finish() {
        if (closed) return;
        try {
            writingSince = System.currentTimeMillis();
            command(0, "FCUnpublish", 6, null, url.key);
            command(0, "deleteStream", 7, null, (double) streamId);
        } catch (IOException ignored) {
        }
        close();
    }

    @Override public void close() {
        closed = true;
        try { socket.close(); } catch (IOException ignored) {}
    }
}
