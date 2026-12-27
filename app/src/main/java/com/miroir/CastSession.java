package com.miroir;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Plays the stream on one Chromecast or Google TV, without Google's libraries: the Cast v2
 * protocol (TLS on port 8009, length-prefixed protobuf messages carrying JSON), the Default Media
 * Receiver, and a LOAD of /live.mp4 as a live stream.
 */
final class CastSession implements TvLink {
    static final String RECEIVER_APP = "CC1AD845";
    static final String NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection";
    static final String NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat";
    static final String NS_RECEIVER = "urn:x-cast:com.google.cast.receiver";
    static final String NS_MEDIA = "urn:x-cast:com.google.cast.media";
    private static final String SENDER = "sender-miroir";
    private static final int PING_MS = 5000;
    /** Cast drops a sender it hasn't heard from in 10 s, and Miroir does the same */
    private static final int SILENT_MS = 15_000;

    enum State { CONNECTING, BUFFERING, PLAYING, ENDED, FAILED }

    interface Listener { void onState(TvLink s, State state); }

    /** Opens the connection to the TV; tests give a plain socket. */
    interface Opener { Socket open(String host, int port) throws IOException; }

    /** The address the TV loads, from the phone's own address as the TV reaches it. */
    interface Address { String forTv(InetAddress phone); }

    final String host, name;
    final int port;
    private final Opener opener;
    private final Listener listener;
    private volatile Socket socket;
    private volatile boolean stopping;
    private volatile State state = State.CONNECTING;
    private Thread thread;
    private int requestId = 1;

    CastSession(String host, int port, String name, Opener opener, Listener listener) {
        this.host = host;
        this.port = port;
        this.name = name;
        this.opener = opener;
        this.listener = listener;
    }

    @Override public String key() { return host; }
    @Override public String name() { return name; }
    @Override public String kind() { return CAST; }
    @Override public State state() { return state; }

    @Override public synchronized void start(Address address) {
        if (thread != null) return;
        thread = new Thread(() -> run(address), "Cast " + name);
        thread.setDaemon(true);
        thread.start();
    }

    /** Ends the cast: the TV closes the player and goes back to what it showed. */
    @Override public void stop() {
        stopping = true;
        Socket s = socket;
        if (s == null) return;
        new Thread(() -> {
            try {
                synchronized (this) {
                    send(s.getOutputStream(), "receiver-0", NS_RECEIVER, new JSONObject()
                        .put("type", "STOP").put("requestId", requestId++));
                }
            } catch (IOException | JSONException ignored) {
            }
            try { s.close(); } catch (IOException ignored) {}
        }, "Cast stop").start();
    }

    private void run(Address address) {
        // One more try if the connection drops while playing: Wi-Fi hiccups
        boolean retried = false;
        while (!stopping) {
            boolean played = false;
            try {
                played = session(address);
            } catch (IOException | JSONException e) {
                if (!stopping) ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "Cast to " + name + ": " + e.getMessage());
            } finally {
                Socket s = socket;
                socket = null;
                if (s != null) try { s.close(); } catch (IOException ignored) {}
            }
            if (stopping || state == State.ENDED) break;
            if (!played || retried) { set(State.FAILED); return; }
            retried = true;
        }
        set(State.ENDED);
    }

    /** One connection; true if it got as far as playing. */
    private boolean session(Address address) throws IOException, JSONException {
        Socket s = opener.open(host, port);
        socket = s;
        if (stopping) return false;
        s.setSoTimeout(1000);
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        synchronized (this) {
            send(out, "receiver-0", NS_CONNECTION, new JSONObject().put("type", "CONNECT"));
            send(out, "receiver-0", NS_RECEIVER, new JSONObject().put("type", "LAUNCH")
                .put("appId", RECEIVER_APP).put("requestId", requestId++));
        }
        String transport = null;
        boolean played = false;
        long lastPing = System.currentTimeMillis(), lastHeard = lastPing;
        DataInputStream data = new DataInputStream(in);
        while (!stopping) {
            long now = System.currentTimeMillis();
            if (now - lastPing >= PING_MS) {
                synchronized (this) { send(out, "receiver-0", NS_HEARTBEAT, new JSONObject().put("type", "PING")); }
                lastPing = now;
            }
            if (now - lastHeard > SILENT_MS) throw new IOException("the TV stopped answering");
            Message m;
            try {
                m = read(data);
            } catch (SocketTimeoutException e) {
                continue;
            }
            lastHeard = System.currentTimeMillis();
            JSONObject json = new JSONObject(m.payload);
            String type = json.optString("type");
            if ("PING".equals(type)) {
                synchronized (this) { send(out, m.source, NS_HEARTBEAT, new JSONObject().put("type", "PONG")); }
            } else if ("CLOSE".equals(type) && m.source.equals(transport)) {
                // Closed on the TV
                set(State.ENDED);
                return played;
            } else if ("RECEIVER_STATUS".equals(type)) {
                String t = transportOf(json);
                if (transport == null && t != null) {
                    transport = t;
                    String url = address.forTv(s.getLocalAddress());
                    synchronized (this) {
                        send(out, transport, NS_CONNECTION, new JSONObject().put("type", "CONNECT"));
                        send(out, transport, NS_MEDIA, load(url, requestId++));
                    }
                } else if (transport != null && t == null) {
                    // Another app took the TV, or it was stopped there
                    set(State.ENDED);
                    return played;
                }
            } else if ("LAUNCH_ERROR".equals(type) || "LOAD_FAILED".equals(type) || "INVALID_REQUEST".equals(type)) {
                throw new IOException(type + " " + json.optString("reason"));
            } else if ("MEDIA_STATUS".equals(type)) {
                JSONArray list = json.optJSONArray("status");
                JSONObject st = list != null && list.length() > 0 ? list.optJSONObject(0) : null;
                if (st == null) continue;
                String player = st.optString("playerState");
                if ("PLAYING".equals(player)) { played = true; set(State.PLAYING); }
                else if ("BUFFERING".equals(player) || "PAUSED".equals(player)) set(State.BUFFERING);
                else if ("IDLE".equals(player) && st.has("idleReason")) {
                    String reason = st.optString("idleReason");
                    if ("ERROR".equals(reason)) throw new IOException("the TV couldn't play the stream");
                    // FINISHED: the stream ended (Miroir restarted it); CANCELLED: stopped on the TV
                    if ("CANCELLED".equals(reason) || "INTERRUPTED".equals(reason)) { set(State.ENDED); return played; }
                    throw new IOException("the stream ended on the TV");
                }
            }
        }
        return played;
    }

    private void set(State s) {
        if (state == s) return;
        state = s;
        listener.onState(this, s);
    }

    static JSONObject load(String url, int requestId) throws JSONException {
        return new JSONObject().put("type", "LOAD").put("requestId", requestId).put("autoplay", true)
            .put("media", new JSONObject().put("contentId", url).put("contentType", "video/mp4")
                .put("streamType", "LIVE")
                .put("metadata", new JSONObject().put("metadataType", 0).put("title", "Miroir")));
    }

    /** The Default Media Receiver's transport, if it runs. */
    static String transportOf(JSONObject status) {
        JSONObject st = status.optJSONObject("status");
        JSONArray apps = st != null ? st.optJSONArray("applications") : null;
        if (apps == null) return null;
        for (int i = 0; i < apps.length(); i++) {
            JSONObject a = apps.optJSONObject(i);
            if (a != null && RECEIVER_APP.equals(a.optString("appId")) && a.has("transportId")) return a.optString("transportId");
        }
        return null;
    }

    // ----- The wire: a 4-byte length, then a CastMessage protobuf -----

    static final class Message {
        final String source, destination, namespace, payload;
        Message(String source, String destination, String namespace, String payload) {
            this.source = source;
            this.destination = destination;
            this.namespace = namespace;
            this.payload = payload;
        }
    }

    private static void send(OutputStream out, String destination, String namespace, JSONObject json) throws IOException {
        out.write(encode(new Message(SENDER, destination, namespace, json.toString())));
        out.flush();
    }

    static byte[] encode(Message m) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        varintField(b, 1, 0);                 // protocol_version CASTV2_1_0
        stringField(b, 2, m.source);
        stringField(b, 3, m.destination);
        stringField(b, 4, m.namespace);
        varintField(b, 5, 0);                 // payload_type STRING
        stringField(b, 6, m.payload);
        byte[] body = b.toByteArray();
        ByteArrayOutputStream framed = new ByteArrayOutputStream(body.length + 4);
        framed.write(body.length >>> 24);
        framed.write(body.length >>> 16);
        framed.write(body.length >>> 8);
        framed.write(body.length);
        framed.write(body, 0, body.length);
        return framed.toByteArray();
    }

    static Message read(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > 1 << 20) throw new IOException("bad message length " + n);
        byte[] body = new byte[n];
        in.readFully(body);
        return decode(body);
    }

    static Message decode(byte[] body) throws IOException {
        String[] text = new String[7];
        int[] at = {0};
        while (at[0] < body.length) {
            long key = varint(body, at);
            int field = (int) (key >>> 3), wire = (int) (key & 7);
            if (wire == 0) {
                varint(body, at);
            } else if (wire == 2) {
                int len = (int) varint(body, at);
                if (len < 0 || at[0] + len > body.length) throw new IOException("bad field length");
                if (field < text.length) text[field] = new String(body, at[0], len, StandardCharsets.UTF_8);
                at[0] += len;
            } else {
                throw new IOException("unexpected wire type " + wire);
            }
        }
        return new Message(nz(text[2]), nz(text[3]), nz(text[4]), text[6] != null ? text[6] : "{}");
    }

    private static String nz(String s) { return s != null ? s : ""; }

    private static long varint(byte[] b, int[] at) throws IOException {
        long v = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (at[0] >= b.length) throw new IOException("truncated");
            int x = b[at[0]++] & 0xff;
            v |= (long) (x & 0x7f) << shift;
            if ((x & 0x80) == 0) return v;
        }
        throw new IOException("varint too long");
    }

    private static void writeVarint(ByteArrayOutputStream b, long v) {
        while ((v & ~0x7fL) != 0) {
            b.write((int) ((v & 0x7f) | 0x80));
            v >>>= 7;
        }
        b.write((int) v);
    }

    private static void varintField(ByteArrayOutputStream b, int field, long v) {
        writeVarint(b, (long) field << 3);
        writeVarint(b, v);
    }

    private static void stringField(ByteArrayOutputStream b, int field, String s) {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        writeVarint(b, (long) field << 3 | 2);
        writeVarint(b, bytes.length);
        b.write(bytes, 0, bytes.length);
    }

    /**
     * Cast devices present a certificate from Google's own device authority, which no system store
     * holds; senders check it with a signed challenge from Google's libraries. Without them the
     * connection is encrypted but the TV isn't proven, which is what every open-source sender does:
     * the worst a fake TV gets is the stream's address with its one-time token.
     */
    static Socket openTls(String host, int port) throws IOException {
        try {
            @SuppressWarnings("CustomX509TrustManager")
            TrustManager any = new X509TrustManager() {
                @android.annotation.SuppressLint("TrustAllX509TrustManager")
                @Override public void checkClientTrusted(X509Certificate[] chain, String auth) {}
                @android.annotation.SuppressLint("TrustAllX509TrustManager")
                @Override public void checkServerTrusted(X509Certificate[] chain, String auth) {}
                @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{any}, new SecureRandom());
            Socket s = ctx.getSocketFactory().createSocket();
            s.connect(new java.net.InetSocketAddress(host, port), 5000);
            return s;
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException(e.getMessage(), e);
        }
    }
}
