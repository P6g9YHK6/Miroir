package com.miroir;

import com.miroir.core.ErrorReporter;

import com.miroir.core.FanOut;
import com.miroir.core.AudioClock;
import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * RTSP (RFC 2326) for NVRs and players: the H.264 stream and the sound, over RTP in the RTSP
 * connection itself (what Frigate and go2rtc use) or over UDP. It shares the web port, which
 * hands it the connections that speak RTSP. One session per connection: it ends when the
 * connection does, which every NVR keeps open while it watches.
 */
final class RtspServer {

    /** What the server needs from the stream. */
    interface Host {
        boolean live();
        /** The H.264 encoder, or null while there is none (being replaced, or none at all). */
        H264Streamer video();
        /** Asks the screen for a frame, for an encoder that has nothing to start from. */
        void needFrame();
        /** "opus", "L16", or null without sound. */
        String audioCodec();
        int audioRate();
        int audioChannels();
        FanOut videoFeed();
        FanOut audioFeed();
        /** Who may watch, or null if anyone may. */
        Login login();
        AuthLimiter limiter();
        void viewersChanged();
        /** The phone's sound alone, without a picture: the stream has only the audio track. */
        default boolean soundOnly() { return false; }
    }

    /** {@code user} null: any name will do, as with a PIN. {@code pin}: also accepted as ?pin= in the address. */
    static final class Login {
        final String user, password;
        final boolean pin;
        Login(String user, String password, boolean pin) { this.user = user; this.password = password; this.pin = pin; }
    }

    static final String REALM = "Miroir";
    static final int VIDEO_PT = 96, AUDIO_PT = 97;
    private static final long REPORT_MS = 5000;
    /** Without RTP in the connection, a client that sends nothing for this long is gone. */
    private static final int UDP_IDLE_MS = 90_000;

    private final Host host;
    private final SecureRandom random = new SecureRandom();
    private final String nonce;
    private final CopyOnWriteArrayList<Socket> clients = new CopyOnWriteArrayList<>();
    private volatile boolean stopped;

    RtspServer(Host host) {
        this.host = host;
        byte[] n = new byte[16];
        random.nextBytes(n);
        nonce = hex(n);
    }

    /** Hangs up on everyone, who come back if they still may. */
    void closeClients() {
        for (Socket c : clients) try { c.close(); } catch (IOException ignored) {}
    }

    void stop() {
        stopped = true;
        closeClients();
        clients.clear();
    }

    // ---- One connection --------------------------------------------------------------------

    private static final class Track {
        final int index;
        RtpPacketizer rtp;
        boolean tcp;
        int rtpChannel, rtcpChannel;
        DatagramSocket rtpSocket, rtcpSocket;
        InetSocketAddress rtpTo, rtcpTo;
        long tsOffset;
        Track(int index) { this.index = index; }
    }

    private final class Connection {
        final Socket socket;
        final InputStream in;
        final OutputStream out;
        final Track[] tracks = new Track[2];
        String session;
        boolean authorized, playing;
        int viewer;
        String userAgent;
        // Set at DESCRIBE time: what the client was told, so the packets match it
        String audioCodec;
        int audioRate, audioChannels;
        boolean soundOnly;

        Connection(Socket socket) throws IOException {
            this.socket = socket;
            this.in = new BufferedInputStream(socket.getInputStream(), 8192);
            this.out = new BufferedOutputStream(socket.getOutputStream(), 16 * 1024);
        }

        void send(Track t, boolean rtcp, byte[] data, int length) throws IOException {
            if (t.tcp) {
                synchronized (out) {
                    out.write('$');
                    out.write(rtcp ? t.rtcpChannel : t.rtpChannel);
                    out.write(length >> 8);
                    out.write(length);
                    out.write(data, 0, length);
                }
            } else {
                DatagramSocket ds = rtcp ? t.rtcpSocket : t.rtpSocket;
                InetSocketAddress to = rtcp ? t.rtcpTo : t.rtpTo;
                if (ds != null && to != null) ds.send(new DatagramPacket(data, length, to));
            }
        }

        void flush() throws IOException { synchronized (out) { out.flush(); } }

        void close() {
            try { socket.close(); } catch (IOException ignored) {}
            for (Track t : tracks) {
                if (t == null) continue;
                if (t.rtpSocket != null) t.rtpSocket.close();
                if (t.rtcpSocket != null) t.rtcpSocket.close();
            }
        }
    }

    /**
     * Serves one RTSP connection on the calling thread until it ends. The web port hands them
     * over once it sees they speak RTSP, so RTSP needs no port of its own.
     */
    void serve(Socket socket) {
        if (stopped) {
            try { socket.close(); } catch (IOException ignored) {}
            return;
        }
        clients.add(socket);
        Connection c = null;
        try {
            socket.setTcpNoDelay(true);
            c = new Connection(socket);
            while (!socket.isClosed()) {
                Request r = readRequest(c.in);
                if (r == null) break;
                if (!handle(c, r)) break;
            }
        } catch (SocketTimeoutException e) {
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "RTSP client silent, closed");
        } catch (IOException ignored) {
            // client went away
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "RTSP error: " + e.getMessage(), e);
        } finally {
            if (c != null) {
                c.close();
                if (c.viewer != 0) {
                    Viewers.remove(c.viewer);
                    host.viewersChanged();
                }
            }
            try { socket.close(); } catch (IOException ignored) {}
            clients.remove(socket);
        }
    }

    static final class Request {
        String method, uri;
        final Map<String, String> headers = new HashMap<>();
        String body = "";
        String cseq() { String s = headers.get("cseq"); return s != null ? s : "0"; }
    }

    /**
     * The next request, skipping RTP and RTCP the client sends in the connection ('$', channel,
     * 16-bit length, data). Null at the end of the connection.
     */
    static Request readRequest(InputStream in) throws IOException {
        while (true) {
            int b = in.read();
            if (b < 0) return null;
            if (b == '$') {
                if (in.read() < 0) return null;
                int hi = in.read(), lo = in.read();
                if (hi < 0 || lo < 0) return null;
                skip(in, (hi << 8) | lo);
                continue;
            }
            if (b == '\r' || b == '\n') continue;
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            head.write(b);
            // The head ends at an empty line; a bare \n\n counts too, as some clients send it
            int newlines = 0;
            while (newlines < 2) {
                int x = in.read();
                if (x < 0) return null;
                head.write(x);
                if (x == '\n') newlines++;
                else if (x != '\r') newlines = 0;
                if (head.size() > 16 * 1024) throw new IOException("RTSP request too long");
            }
            String[] lines = head.toString("UTF-8").split("\r?\n");
            String[] first = lines[0].split(" ");
            if (first.length < 3) throw new IOException("Bad RTSP request line");
            Request r = new Request();
            r.method = first[0].toUpperCase(Locale.ROOT);
            r.uri = first[1];
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) {
                    r.headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT), lines[i].substring(colon + 1).trim());
                }
            }
            String len = r.headers.get("content-length");
            if (len != null) {
                int n = Integer.parseInt(len.trim());
                if (n < 0 || n > 64 * 1024) throw new IOException("RTSP body too long");
                byte[] body = new byte[n];
                int got = 0;
                while (got < n) {
                    int k = in.read(body, got, n - got);
                    if (k < 0) return null;
                    got += k;
                }
                r.body = new String(body, StandardCharsets.UTF_8);
            }
            return r;
        }
    }

    private static void skip(InputStream in, int n) throws IOException {
        while (n > 0) {
            long k = in.skip(n);
            if (k <= 0) {
                if (in.read() < 0) throw new IOException("closed");
                k = 1;
            }
            n -= (int) k;
        }
    }

    /** Answers one request; false ends the connection. */
    private boolean handle(Connection c, Request r) throws IOException {
        if (c.userAgent == null) c.userAgent = r.headers.get("user-agent");
        if (r.method.equals("OPTIONS")) {
            reply(c, r, 200, "OK", "Public: OPTIONS, DESCRIBE, SETUP, PLAY, PAUSE, TEARDOWN, GET_PARAMETER, SET_PARAMETER\r\n", null);
            return true;
        }
        if (!c.authorized) {
            String refusal = authorize(c.socket.getInetAddress(), r);
            if (refusal != null) {
                reply(c, r, refusal.startsWith("WWW") ? 401 : 403, refusal.startsWith("WWW") ? "Unauthorized" : "Forbidden",
                    refusal.startsWith("WWW") ? refusal : "", null);
                return true;
            }
            c.authorized = true;
        }
        switch (r.method) {
            case "DESCRIBE":      return describe(c, r);
            case "SETUP":         return setup(c, r);
            case "PLAY":          return play(c, r);
            case "PAUSE":
            case "GET_PARAMETER":
            case "SET_PARAMETER": reply(c, r, 200, "OK", sessionHeader(c), null); return true;
            case "TEARDOWN":      reply(c, r, 200, "OK", sessionHeader(c), null); return false;
            default:              reply(c, r, 501, "Not Implemented", "", null); return true;
        }
    }

    private String sessionHeader(Connection c) { return c.session != null ? "Session: " + c.session + ";timeout=60\r\n" : ""; }

    private boolean describe(Connection c, Request r) throws IOException {
        if (!host.live()) { reply(c, r, 503, "Service Unavailable", "", null); return true; }
        boolean soundOnly = host.soundOnly();
        H264Streamer s = soundOnly ? null : awaitVideo();
        c.audioCodec = host.audioCodec();
        // Sound only, a stream needs its sound; else its picture
        if (soundOnly ? c.audioCodec == null : s == null) {
            reply(c, r, 503, "Service Unavailable", "", null);
            return true;
        }
        c.soundOnly = soundOnly;
        c.audioRate = host.audioRate();
        c.audioChannels = host.audioChannels();
        String local = c.socket.getLocalAddress().getHostAddress();
        String sdp = s == null ? sdp(local, null, null, 0, c.audioCodec, c.audioRate, c.audioChannels)
            : sdp(local, s.sps(), s.pps(), s.fps(), c.audioCodec, c.audioRate, c.audioChannels);
        String base = r.uri.endsWith("/") ? r.uri : r.uri + "/";
        reply(c, r, 200, "OK", "Content-Base: " + base + "\r\nContent-Type: application/sdp\r\n", sdp);
        return true;
    }

    /** The encoder once it has its SPS and PPS, waiting a little through a restart. */
    private H264Streamer awaitVideo() {
        try {
            long deadline = System.currentTimeMillis() + 4000;
            boolean asked = false;
            while (System.currentTimeMillis() < deadline && host.live()) {
                H264Streamer s = host.video();
                if (s != null) {
                    if (s.sps() != null) return s;
                    if (!asked) { host.needFrame(); asked = true; }
                    s.awaitFormat(Math.max(1, deadline - System.currentTimeMillis()));
                    if (s.sps() != null) return s;
                } else {
                    Thread.sleep(50);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }

    static String sdp(String localIp, byte[] sps, byte[] pps, int fps, String audioCodec, int audioRate, int audioChannels) {
        boolean v6 = localIp.contains(":");
        StringBuilder b = new StringBuilder()
            .append("v=0\r\n")
            .append("o=- ").append(System.currentTimeMillis()).append(" 1 IN ").append(v6 ? "IP6 " : "IP4 ").append(localIp).append("\r\n")
            .append("s=Miroir\r\n")
            .append("c=IN ").append(v6 ? "IP6 ::" : "IP4 0.0.0.0").append("\r\n")
            .append("t=0 0\r\n")
            .append("a=control:*\r\n")
            .append("a=range:npt=now-\r\n");
        // Without a picture (sound only) the description has just the sound
        if (sps != null) {
            b.append("m=video 0 RTP/AVP ").append(VIDEO_PT).append("\r\n")
                .append("a=rtpmap:").append(VIDEO_PT).append(" H264/90000\r\n")
                .append("a=fmtp:").append(VIDEO_PT).append(" packetization-mode=1;profile-level-id=")
                .append(String.format(Locale.ROOT, "%02x%02x%02x", sps[1] & 0xff, sps[2] & 0xff, sps[3] & 0xff))
                .append(";sprop-parameter-sets=").append(Base64.encodeToString(sps, Base64.NO_WRAP))
                .append(',').append(Base64.encodeToString(pps, Base64.NO_WRAP)).append("\r\n");
            if (fps > 0) b.append("a=framerate:").append(fps).append("\r\n");
            b.append("a=control:trackID=0\r\n");
        }
        if ("opus".equals(audioCodec)) {
            b.append("m=audio 0 RTP/AVP ").append(AUDIO_PT).append("\r\n")
                // RFC 7587: always written as 48000/2, whatever is really sent
                .append("a=rtpmap:").append(AUDIO_PT).append(" opus/48000/2\r\n");
            if (audioChannels == 2) b.append("a=fmtp:").append(AUDIO_PT).append(" stereo=1;sprop-stereo=1\r\n");
            b.append("a=control:trackID=1\r\n");
        } else if ("L16".equals(audioCodec)) {
            b.append("m=audio 0 RTP/AVP ").append(AUDIO_PT).append("\r\n")
                .append("a=rtpmap:").append(AUDIO_PT).append(" L16/").append(audioRate).append('/').append(audioChannels).append("\r\n")
                .append("a=control:trackID=1\r\n");
        }
        return b.toString();
    }

    /** What a SETUP asks for. */
    static final class Transport {
        boolean tcp, multicast;
        int first = -1, second = -1; // interleaved channels, or the client's UDP ports
    }

    static Transport parseTransport(String header) {
        if (header == null) return null;
        // Several choices, by preference: the first one we can do
        for (String option : header.split(",")) {
            Transport t = new Transport();
            String o = option.trim();
            String lower = o.toLowerCase(Locale.ROOT);
            if (!lower.startsWith("rtp/avp")) continue;
            t.tcp = lower.startsWith("rtp/avp/tcp");
            t.multicast = lower.contains(";multicast");
            Matcher m = Pattern.compile(t.tcp ? "interleaved=(\\d+)(?:-(\\d+))?" : "client_port=(\\d+)(?:-(\\d+))?").matcher(lower);
            if (m.find()) {
                t.first = Integer.parseInt(m.group(1));
                t.second = m.group(2) != null ? Integer.parseInt(m.group(2)) : t.first + 1;
            }
            if (t.multicast) continue;
            if (!t.tcp && t.first < 0) continue;
            return t;
        }
        Transport none = new Transport();
        none.multicast = true;
        return none;
    }

    static int trackOf(String uri) {
        Matcher m = Pattern.compile("trackID=(\\d+)").matcher(uri);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private boolean setup(Connection c, Request r) throws IOException {
        int index = trackOf(r.uri);
        boolean hasAudio = c.audioCodec != null;
        if (index < 0 || index > 1 || (index == 1 && !hasAudio) || (index == 0 && c.soundOnly)) {
            reply(c, r, 404, "Not Found", "", null);
            return true;
        }
        Transport tp = parseTransport(r.headers.get("transport"));
        if (tp == null || tp.multicast) {
            reply(c, r, 461, "Unsupported Transport", "", null);
            return true;
        }
        if (c.session == null) {
            byte[] id = new byte[8];
            random.nextBytes(id);
            c.session = hex(id).toUpperCase(Locale.ROOT);
        }
        Track t = new Track(index);
        int clock = index == 0 ? 90_000 : "opus".equals(c.audioCodec) ? 48_000 : c.audioRate;
        t.rtp = new RtpPacketizer(index == 0 ? VIDEO_PT : AUDIO_PT, clock, random.nextInt(), random.nextInt());
        t.tsOffset = random.nextInt() & 0xffffffffL;
        t.tcp = tp.tcp;
        String answer;
        String ssrc = String.format(Locale.ROOT, "%08X", t.rtp.ssrc());
        if (tp.tcp) {
            t.rtpChannel = tp.first >= 0 ? tp.first : 2 * index;
            t.rtcpChannel = tp.first >= 0 ? tp.second : 2 * index + 1;
            answer = "RTP/AVP/TCP;unicast;interleaved=" + t.rtpChannel + "-" + t.rtcpChannel + ";ssrc=" + ssrc;
        } else {
            InetAddress peer = c.socket.getInetAddress();
            t.rtpTo = new InetSocketAddress(peer, tp.first);
            t.rtcpTo = new InetSocketAddress(peer, tp.second);
            DatagramSocket[] pair = udpPair();
            t.rtpSocket = pair[0];
            t.rtcpSocket = pair[1];
            answer = "RTP/AVP;unicast;client_port=" + tp.first + "-" + tp.second
                + ";server_port=" + pair[0].getLocalPort() + "-" + pair[1].getLocalPort() + ";ssrc=" + ssrc;
            // Nothing comes back in the connection, so it's watched for keepalives instead
            c.socket.setSoTimeout(UDP_IDLE_MS);
        }
        Track old = c.tracks[index];
        if (old != null) {
            if (old.rtpSocket != null) old.rtpSocket.close();
            if (old.rtcpSocket != null) old.rtcpSocket.close();
        }
        c.tracks[index] = t;
        reply(c, r, 200, "OK", "Transport: " + answer + "\r\n" + sessionHeader(c), null);
        return true;
    }

    /** An even port for RTP and the next one up for RTCP, as RFC 3550 likes; any two if that fails. */
    private DatagramSocket[] udpPair() throws SocketException {
        for (int i = 0; i < 20; i++) {
            int port = 20_000 + 2 * random.nextInt(20_000);
            DatagramSocket a = null;
            try {
                a = new DatagramSocket(port);
                return new DatagramSocket[]{a, new DatagramSocket(port + 1)};
            } catch (SocketException e) {
                if (a != null) a.close();
            }
        }
        return new DatagramSocket[]{new DatagramSocket(), new DatagramSocket()};
    }

    private boolean play(Connection c, Request r) throws IOException {
        if (c.tracks[0] == null && c.tracks[1] == null) {
            reply(c, r, 455, "Method Not Valid in This State", "", null);
            return true;
        }
        reply(c, r, 200, "OK", sessionHeader(c) + "Range: npt=now-\r\n", null);
        if (c.playing) return true;
        c.playing = true;
        Map<String, String> h = new HashMap<>();
        if (c.userAgent != null) h.put("user-agent", c.userAgent);
        c.viewer = Viewers.add(c.socket.getInetAddress().getHostAddress(), h, Viewers.RTSP);
        host.viewersChanged();
        ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "RTSP client playing: " + c.socket.getInetAddress().getHostAddress()
            + (c.tracks[0] != null && c.tracks[0].tcp ? " (TCP)" : " (UDP)"));

        Track video = c.tracks[0], audio = c.tracks[1];
        if (video != null) startThread("RtspVideo", () -> host.videoFeed().serve(c.socket, chunk -> sendVideo(c, video, chunk), true));
        if (audio != null) startThread("RtspAudio", () -> host.audioFeed().serve(c.socket, chunk -> sendAudio(c, audio, chunk), false));
        startThread("RtspReports", () -> reports(c));
        return true;
    }

    private static void startThread(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }

    /** A raw record from {@link H264Streamer#rawRecord}: size, flags, timestamp in µs, then Annex B. */
    private void sendVideo(Connection c, Track t, byte[] record) throws IOException {
        if (record.length < H264Streamer.RAW_HEADER) return;
        ByteBuffer b = ByteBuffer.wrap(record);
        int size = b.getInt();
        b.get();
        long ptsUs = b.getLong();
        long ts = t.tsOffset + ptsUs * 9 / 100;
        t.rtp.h264(record, H264Streamer.RAW_HEADER, Math.min(size, record.length - H264Streamer.RAW_HEADER), ts,
            (data, length) -> c.send(t, false, data, length));
        if (t.tcp) c.flush();
    }

    /** An audio chunk: timestamp in µs, then the payload (an Opus packet, or 16-bit big-endian samples). */
    private void sendAudio(Connection c, Track t, byte[] chunk) throws IOException {
        if (chunk.length <= 8) return;
        long ptsUs = ByteBuffer.wrap(chunk).getLong();
        boolean opus = "opus".equals(c.audioCodec);
        long clock = opus ? 48_000 : c.audioRate;
        long ts = t.tsOffset + ptsUs * clock / 1_000_000;
        t.rtp.audio(chunk, 8, chunk.length - 8, ts, opus ? 0 : 2 * c.audioChannels,
            (data, length) -> c.send(t, false, data, length));
        if (t.tcp) c.flush();
    }

    private void reports(Connection c) {
        try {
            // The first one soon: players line the tracks up when it comes, and jump if it's late
            long wait = 500;
            while (!c.socket.isClosed()) {
                Thread.sleep(wait);
                wait = REPORT_MS;
                long nowMs = System.currentTimeMillis(), nowUs = AudioClock.nowUs();
                for (Track t : c.tracks) {
                    if (t == null) continue;
                    // Picture and sound are stamped on the same clock: now on it, in the track's units
                    long clock = t.index == 0 ? 90_000 : "opus".equals(c.audioCodec) ? 48_000 : c.audioRate;
                    byte[] sr = t.rtp.senderReport(nowMs, t.tsOffset + nowUs * clock / 1_000_000);
                    if (sr != null) c.send(t, true, sr, sr.length);
                }
                c.flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            c.close();
        }
    }

    private void reply(Connection c, Request r, int code, String text, String headers, String body) throws IOException {
        byte[] b = body != null ? body.getBytes(StandardCharsets.UTF_8) : new byte[0];
        String head = "RTSP/1.0 " + code + " " + text + "\r\nCSeq: " + r.cseq() + "\r\nServer: Miroir\r\n" + headers
            + (b.length > 0 ? "Content-Length: " + b.length + "\r\n" : "") + "\r\n";
        synchronized (c.out) {
            c.out.write(head.getBytes(StandardCharsets.UTF_8));
            c.out.write(b);
            c.out.flush();
        }
    }

    // ---- Who may watch -----------------------------------------------------------------------

    /** Null to let the request through, else the refusal: a WWW-Authenticate challenge, or "" when blocked. */
    private String authorize(InetAddress from, Request r) {
        Login login = host.login();
        if (login == null) return null;
        AuthLimiter limiter = host.limiter();
        String key = AuthLimiter.keyFor(from);
        if (limiter.blockedMs(key) > 0) return "";
        String tried = r.headers.get("authorization");
        String pin = login.pin ? pinIn(r.uri) : null;
        boolean ok = (pin != null && MiroirService.constantTimeEquals(pin, login.password))
            || (tried != null && credentialsOk(tried, r.method, login, nonce));
        if (ok) {
            limiter.right(key);
            return null;
        }
        String attempt = pin != null ? pin : tried;
        if (attempt != null && limiter.wrong(key, attempt) > 0) {
            ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "Too many wrong RTSP logins from " + from.getHostAddress()
                + ", blocked for " + AuthLimiter.BLOCK_MS / 60_000 + " minutes");
            return "";
        }
        return "WWW-Authenticate: Digest realm=\"" + REALM + "\", nonce=\"" + nonce + "\"\r\n"
            + "WWW-Authenticate: Basic realm=\"" + REALM + "\"\r\n";
    }

    /** The PIN given in the address as ?pin=, up to the next & or /. */
    static String pinIn(String uri) {
        Matcher m = Pattern.compile("[?&]pin=([^&/]*)").matcher(uri);
        return m.find() ? m.group(1) : null;
    }

    /** An Authorization header, Basic or Digest (RFC 2617 without qop, the way RTSP clients use it). */
    static boolean credentialsOk(String authorization, String method, Login login, String nonce) {
        if (authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
            try {
                String creds = new String(Base64.decode(authorization.substring(6).trim(), Base64.DEFAULT), StandardCharsets.UTF_8);
                int sep = creds.indexOf(':');
                if (sep < 0) return false;
                return userOk(creds.substring(0, sep), login) & MiroirService.constantTimeEquals(creds.substring(sep + 1), login.password);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        if (!authorization.regionMatches(true, 0, "Digest ", 0, 7)) return false;
        Map<String, String> p = digestParams(authorization.substring(7));
        String user = p.get("username"), uri = p.get("uri"), response = p.get("response");
        if (user == null || uri == null || response == null || !nonce.equals(p.get("nonce"))) return false;
        String ha1 = md5(user + ":" + REALM + ":" + login.password);
        String ha2 = md5(method + ":" + uri);
        String qop = p.get("qop");
        String expected = qop != null
            ? md5(ha1 + ":" + nonce + ":" + p.get("nc") + ":" + p.get("cnonce") + ":" + qop + ":" + ha2)
            : md5(ha1 + ":" + nonce + ":" + ha2);
        return userOk(user, login) & MiroirService.constantTimeEquals(response.toLowerCase(Locale.ROOT), expected);
    }

    private static boolean userOk(String user, Login login) {
        return login.user == null || MiroirService.constantTimeEquals(user, login.user);
    }

    static Map<String, String> digestParams(String s) {
        Map<String, String> p = new HashMap<>();
        Matcher m = Pattern.compile("(\\w+)\\s*=\\s*(?:\"([^\"]*)\"|([^,\\s]*))").matcher(s);
        while (m.find()) p.put(m.group(1).toLowerCase(Locale.ROOT), m.group(2) != null ? m.group(2) : m.group(3));
        return p;
    }

    static String md5(String s) {
        try {
            return hex(MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        return s.toString();
    }
}
