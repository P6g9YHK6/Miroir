package com.miroir.rtsp;

import com.miroir.core.AuthLimiter;
import com.miroir.core.Hub;
import com.miroir.core.Login;
import com.miroir.core.RawRecord;
import com.miroir.core.Rtsp;
import android.util.Base64;

import com.miroir.core.ErrorReporter;

import com.miroir.core.FanOut;
import com.miroir.core.AudioClock;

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

    static final String REALM = Login.REALM;
    static final int VIDEO_PT = 96, AUDIO_PT = 97;
    private static final long REPORT_MS = 5000;
    /** Without RTP in the connection, a client that sends nothing for this long is gone. */
    private static final int UDP_IDLE_MS = 90_000;

    private final Rtsp.Feed host;
    private final SecureRandom random = new SecureRandom();
    private final String nonce;
    private final CopyOnWriteArrayList<Socket> clients = new CopyOnWriteArrayList<>();
    private volatile boolean stopped;

    /** Cuts each track into RTP packets: the rtp module. */
    private final com.miroir.core.Rtp packets;

    RtspServer(Rtsp.Feed host, com.miroir.core.Rtp packets) {
        this.packets = packets;
        this.host = host;
        byte[] n = new byte[16];
        random.nextBytes(n);
        nonce = Login.hex(n);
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
        com.miroir.core.Rtp.Track rtp;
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
        // The picture in H.265 (RFC 7798), else H.264
        boolean hevc;
        int viewer;
        String userAgent;
        // Set at DESCRIBE time: what the client was told, so the packets match it
        String audioCodec;
        int audioRate, audioChannels;
        boolean soundOnly;
        /** Its first report about a track was logged: once per viewer. */
        volatile boolean heard;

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

        /** What the client sends in the connection: RTCP on a track's channel goes to its track. */
        void rtcpIn(int channel, byte[] data) {
            for (Track t : tracks) if (t != null && t.tcp && t.rtcpChannel == channel && t.rtp.rtcp(data, 0, data.length)) reported(true);
        }

        /** Logs the viewer's first Receiver Report, which the device test looks for. */
        void reported(boolean tcp) {
            if (heard) return;
            heard = true;
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "RTSP client reports back (" + (tcp ? "TCP" : "UDP") + ")");
        }

        void flush() throws IOException { synchronized (out) { out.flush(); } }

        void close() {
            try { socket.close(); } catch (IOException ignored) {}
            for (Track t : tracks) {
                if (t == null) continue;
                t.rtp.close();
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
                final Connection conn = c;
                Request r = readRequest(c.in, conn::rtcpIn);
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
                    host.viewerOut(c.viewer);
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

    /** RTP or RTCP the client sends in the connection. */
    interface Interleaved { void data(int channel, byte[] data); }

    static Request readRequest(InputStream in) throws IOException { return readRequest(in, null); }

    /**
     * The next request, handing RTP and RTCP the client sends in the connection ('$', channel,
     * 16-bit length, data) to {@code interleaved}, or skipping it. Null at the end of the connection.
     */
    static Request readRequest(InputStream in, Interleaved interleaved) throws IOException {
        while (true) {
            int b = in.read();
            if (b < 0) return null;
            if (b == '$') {
                int channel = in.read();
                if (channel < 0) return null;
                int hi = in.read(), lo = in.read();
                if (hi < 0 || lo < 0) return null;
                int n = (hi << 8) | lo;
                if (interleaved == null) {
                    skip(in, n);
                    continue;
                }
                byte[] data = new byte[n];
                int got = 0;
                while (got < n) {
                    int k = in.read(data, got, n - got);
                    if (k < 0) return null;
                    got += k;
                }
                interleaved.data(channel, data);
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
        Hub.Video s = soundOnly ? null : awaitVideo();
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
        c.hevc = s != null && s.config.isH265();
        String sdp = s == null ? sdp(local, (com.miroir.core.CodecConfig) null, 0, c.audioCodec, c.audioRate, c.audioChannels)
            : sdp(local, s.config, host.fps(), c.audioCodec, c.audioRate, c.audioChannels);
        String base = r.uri.endsWith("/") ? r.uri : r.uri + "/";
        reply(c, r, 200, "OK", "Content-Base: " + base + "\r\nContent-Type: application/sdp\r\n", sdp);
        return true;
    }

    /** The encoder once it has its SPS and PPS, waiting a little through a restart. */
    private Hub.Video awaitVideo() {
        try {
            return host.awaitVideo(4000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    static String sdp(String localIp, byte[] sps, byte[] pps, int fps, String audioCodec, int audioRate, int audioChannels) {
        return sdp(localIp, sps != null ? com.miroir.core.CodecConfig.h264(sps, pps) : null, fps, audioCodec, audioRate, audioChannels);
    }

    /** H.264 by RFC 6184, H.265 by RFC 7798 with its VPS, SPS and PPS; null for sound only. */
    static String sdp(String localIp, com.miroir.core.CodecConfig video, int fps, String audioCodec, int audioRate, int audioChannels) {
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
        if (video != null && video.isH265()) {
            b.append("m=video 0 RTP/AVP ").append(VIDEO_PT).append("\r\n")
                .append("a=rtpmap:").append(VIDEO_PT).append(" H265/90000\r\n")
                .append("a=fmtp:").append(VIDEO_PT)
                .append(" sprop-vps=").append(Base64.encodeToString(video.get(0), Base64.NO_WRAP))
                .append(";sprop-sps=").append(Base64.encodeToString(video.get(1), Base64.NO_WRAP))
                .append(";sprop-pps=").append(Base64.encodeToString(video.get(2), Base64.NO_WRAP)).append("\r\n");
            if (fps > 0) b.append("a=framerate:").append(fps).append("\r\n");
            b.append("a=control:trackID=0\r\n");
        } else if (video != null) {
            byte[] sps = video.get(0), pps = video.get(1);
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
        // Several choices, by preference: the first one the server can do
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
            c.session = Login.hex(id).toUpperCase(Locale.ROOT);
        }
        Track t = new Track(index);
        int clock = index == 0 ? 90_000 : "opus".equals(c.audioCodec) ? 48_000 : c.audioRate;
        t.rtp = packets.track(index == 0 ? VIDEO_PT : AUDIO_PT, clock, random.nextInt(), random.nextInt());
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
            old.rtp.close();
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
        c.viewer = host.viewerIn(c.socket.getInetAddress().getHostAddress(), h);
        host.viewersChanged();
        ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "RTSP client playing: " + c.socket.getInetAddress().getHostAddress()
            + (c.tracks[0] != null && c.tracks[0].tcp ? " (TCP)" : " (UDP)"));

        Track video = c.tracks[0], audio = c.tracks[1];
        if (video != null) startThread("RtspVideo", () -> host.videoFeed().serve(c.socket, new FanOut.Sink() {
            @Override public void write(byte[] chunk) throws IOException { sendVideo(c, video, chunk); }
            @Override public void missed(int chunks) { video.rtp.missed(chunks); }
        }, true));
        if (audio != null) startThread("RtspAudio", () -> host.audioFeed().serve(c.socket, new FanOut.Sink() {
            @Override public void write(byte[] chunk) throws IOException { sendAudio(c, audio, chunk); }
            @Override public void missed(int chunks) { audio.rtp.missed(chunks); }
        }, false));
        startThread("RtspReports", () -> reports(c));
        for (Track t : c.tracks) if (t != null && t.rtcpSocket != null) startThread("RtspRtcp", () -> rtcpIn(c, t));
        return true;
    }

    private static void startThread(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }

    /** A raw record from {@link RawRecord}: size, flags, timestamp in µs, then Annex B. */
    private void sendVideo(Connection c, Track t, byte[] record) throws IOException {
        if (record.length < RawRecord.HEADER) return;
        ByteBuffer b = ByteBuffer.wrap(record);
        int size = b.getInt();
        b.get();
        long ptsUs = b.getLong();
        long ts = t.tsOffset + ptsUs * 9 / 100;
        int length = Math.min(size, record.length - RawRecord.HEADER);
        if (c.hevc) t.rtp.h265(record, RawRecord.HEADER, length, ts, (data, n) -> c.send(t, false, data, n));
        else t.rtp.h264(record, RawRecord.HEADER, length, ts, (data, n) -> c.send(t, false, data, n));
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

    /** Over UDP, the client's Receiver Reports come to the track's RTCP port: only from the client. */
    private static void rtcpIn(Connection c, Track t) {
        byte[] buf = new byte[1500];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        InetAddress peer = c.socket.getInetAddress();
        try {
            while (!c.socket.isClosed() && !t.rtcpSocket.isClosed()) {
                p.setLength(buf.length);
                t.rtcpSocket.receive(p);
                if (peer.equals(p.getAddress()) && t.rtp.rtcp(buf, 0, p.getLength())) c.reported(false);
            }
        } catch (IOException ignored) {
            // the socket closed with the session
        }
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
        boolean ok = (pin != null && login.usable() && Login.same(pin, login.password))
            || (tried != null && credentialsOk(tried, r.method, login, nonce));
        if (ok) {
            limiter.right(key);
            return null;
        }
        // A digest answer changes with its cnonce and count: counted by its user name
        boolean digest = pin == null && tried != null && tried.regionMatches(true, 0, "Digest ", 0, 7);
        String attempt = pin != null ? pin : digest ? "digest:" + Login.digestParams(tried.substring(7)).get("username") : tried;
        if (attempt != null && limiter.wrong(key, attempt, digest) > 0) {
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

    static boolean credentialsOk(String authorization, String method, Login login, String nonce) {
        return Login.credentialsOk(authorization, method, login, nonce);
    }

    static String md5(String s) { return Login.md5(s); }
}
