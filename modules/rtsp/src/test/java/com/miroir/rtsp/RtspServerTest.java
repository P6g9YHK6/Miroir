package com.miroir.rtsp;

import com.miroir.core.AuthLimiter;
import com.miroir.core.FanOut;
import com.miroir.core.Hub;
import com.miroir.core.Login;
import com.miroir.core.RawRecord;
import com.miroir.core.Rtsp;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RtspServerTest {

    private static final byte[] SPS = {0x67, 0x42, (byte) 0xc0, 0x1f, (byte) 0xda, 0x01};
    private static final byte[] PPS = {0x68, (byte) 0xce, 0x3c, (byte) 0x80};

    private RtspServer server;
    private java.net.ServerSocket listener;
    private Login login;
    private final AuthLimiter limiter = new AuthLimiter(System::currentTimeMillis);
    private final FanOut video = new FanOut(90, null);
    private final FanOut audio = new FanOut(90, null);

    @After
    public void tearDown() throws IOException {
        if (server != null) server.stop();
        if (listener != null) listener.close();
    }

    private boolean soundOnly;
    /** The picture when it isn't the H.264 one */
    private Hub.Video picture;

    private int start(String audioCodec) throws Exception {
        Hub.Video enc = soundOnly ? null : picture != null ? picture : new Hub.Video(SPS, PPS, 640, 360, "avc1.42c01f");
        server = new RtspServer(new Rtsp.Feed() {
            @Override public boolean live() { return true; }
            @Override public Hub.Video awaitVideo(long ms) { return enc; }
            @Override public int fps() { return 30; }
            @Override public String audioCodec() { return audioCodec; }
            @Override public int audioRate() { return 44100; }
            @Override public int audioChannels() { return 2; }
            @Override public FanOut videoFeed() { return video; }
            @Override public FanOut audioFeed() { return audio; }
            @Override public Login login() { return login; }
            @Override public AuthLimiter limiter() { return limiter; }
            @Override public void viewersChanged() {}
            @Override public int viewerIn(String address, Map<String, String> headers) { return 1; }
            @Override public void viewerOut(int id) {}
            @Override public boolean soundOnly() { return soundOnly; }
        }, new com.miroir.rtp.RtpFormat());
        // Stands in for the web port, which hands RTSP connections over
        listener = new java.net.ServerSocket(0);
        java.net.ServerSocket l = listener;
        Thread accept = new Thread(() -> {
            while (!l.isClosed()) {
                try {
                    Socket c = l.accept();
                    new Thread(() -> server.serve(c)).start();
                } catch (IOException e) {
                    return;
                }
            }
        });
        accept.setDaemon(true);
        accept.start();
        return l.getLocalPort();
    }

    /** Sends a request and reads the answer's head and body. */
    private static String ask(Socket s, String request) throws IOException {
        OutputStream out = s.getOutputStream();
        out.write(request.getBytes(StandardCharsets.UTF_8));
        out.flush();
        InputStream in = s.getInputStream();
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int nl = 0;
        while (nl < 2) {
            int b = in.read();
            if (b < 0) break;
            head.write(b);
            if (b == '\n') nl++; else if (b != '\r') nl = 0;
        }
        String h = head.toString("UTF-8");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("Content-Length: (\\d+)").matcher(h);
        if (m.find()) {
            byte[] body = new byte[Integer.parseInt(m.group(1))];
            int got = 0;
            while (got < body.length) got += in.read(body, got, body.length - got);
            h += new String(body, StandardCharsets.UTF_8);
        }
        return h;
    }

    @Test
    public void describeSetupPlayThenRtpInTheConnection() throws Exception {
        int port = start("opus");
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            String url = "rtsp://127.0.0.1:" + port + "/live";
            String options = ask(s, "OPTIONS " + url + " RTSP/1.0\r\nCSeq: 1\r\n\r\n");
            assertTrue(options, options.startsWith("RTSP/1.0 200") && options.contains("CSeq: 1") && options.contains("DESCRIBE"));

            String sdp = ask(s, "DESCRIBE " + url + " RTSP/1.0\r\nCSeq: 2\r\nAccept: application/sdp\r\n\r\n");
            assertTrue(sdp, sdp.contains("Content-Base: " + url + "/"));
            assertTrue(sdp, sdp.contains("a=rtpmap:96 H264/90000"));
            assertTrue(sdp, sdp.contains("profile-level-id=42c01f"));
            assertTrue(sdp, sdp.contains("sprop-parameter-sets=Z0LAH9oB,aM48gA=="));
            assertTrue(sdp, sdp.contains("a=rtpmap:97 opus/48000/2"));
            assertTrue(sdp, sdp.contains("a=control:trackID=1"));

            String setup = ask(s, "SETUP " + url + "/trackID=0 RTSP/1.0\r\nCSeq: 3\r\nTransport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n\r\n");
            assertTrue(setup, setup.contains("Transport: RTP/AVP/TCP;unicast;interleaved=0-1"));
            java.util.regex.Matcher session = java.util.regex.Pattern.compile("Session: (\\w+)").matcher(setup);
            assertTrue(session.find());

            String play = ask(s, "PLAY " + url + " RTSP/1.0\r\nCSeq: 4\r\nSession: " + session.group(1) + "\r\n\r\n");
            assertTrue(play, play.startsWith("RTSP/1.0 200"));

            long deadline = System.currentTimeMillis() + 3000;
            while (video.size() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(10);
            byte[] idr = {0x65, 9, 9, 9};
            video.publish(RawRecord.make(RawRecord.withStartCodes(SPS, PPS), RawRecord.withStartCodes(idr), 1_000_000, true), true);

            InputStream in = s.getInputStream();
            int[] types = new int[3];
            for (int i = 0; i < 3; i++) {
                assertEquals('$', in.read());
                assertEquals(0, in.read());
                int len = (in.read() << 8) | in.read();
                byte[] pk = new byte[len];
                int got = 0;
                while (got < len) got += in.read(pk, got, len - got);
                assertEquals(96, pk[1] & 0x7f);
                assertEquals("marker only on the frame's last packet", i == 2, (pk[1] & 0x80) != 0);
                types[i] = pk[12] & 0x1f;
            }
            assertEquals(7, types[0]);
            assertEquals(8, types[1]);
            assertEquals(5, types[2]);
        }
    }

    @Test
    public void noAudioTrackWithoutSound() throws Exception {
        int port = start(null);
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            String url = "rtsp://127.0.0.1:" + port + "/live";
            String sdp = ask(s, "DESCRIBE " + url + " RTSP/1.0\r\nCSeq: 1\r\n\r\n");
            assertFalse(sdp.contains("m=audio"));
            String setup = ask(s, "SETUP " + url + "/trackID=1 RTSP/1.0\r\nCSeq: 2\r\nTransport: RTP/AVP/TCP;interleaved=2-3\r\n\r\n");
            assertTrue(setup, setup.startsWith("RTSP/1.0 404"));
            String multicast = ask(s, "SETUP " + url + "/trackID=0 RTSP/1.0\r\nCSeq: 3\r\nTransport: RTP/AVP;multicast\r\n\r\n");
            assertTrue(multicast, multicast.startsWith("RTSP/1.0 461"));
        }
    }

    @Test
    public void soundOnlyHasJustTheSound() throws Exception {
        soundOnly = true;
        int port = start("opus");
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            String url = "rtsp://127.0.0.1:" + port + "/live";
            String sdp = ask(s, "DESCRIBE " + url + " RTSP/1.0\r\nCSeq: 1\r\n\r\n");
            assertTrue(sdp, sdp.startsWith("RTSP/1.0 200") && sdp.contains("m=audio") && sdp.contains("opus/48000/2"));
            assertFalse(sdp, sdp.contains("m=video"));
            String video = ask(s, "SETUP " + url + "/trackID=0 RTSP/1.0\r\nCSeq: 2\r\nTransport: RTP/AVP/TCP;interleaved=0-1\r\n\r\n");
            assertTrue(video, video.startsWith("RTSP/1.0 404"));
            String audio = ask(s, "SETUP " + url + "/trackID=1 RTSP/1.0\r\nCSeq: 3\r\nTransport: RTP/AVP/TCP;interleaved=2-3\r\n\r\n");
            assertTrue(audio, audio.startsWith("RTSP/1.0 200"));
            java.util.regex.Matcher session = java.util.regex.Pattern.compile("Session: (\\w+)").matcher(audio);
            assertTrue(audio, session.find());
            String play = ask(s, "PLAY " + url + " RTSP/1.0\r\nCSeq: 4\r\nSession: " + session.group(1) + "\r\n\r\n");
            assertTrue(play, play.startsWith("RTSP/1.0 200"));
        }
    }

    @Test
    public void soundOnlyWithoutSoundHasNothingToSay() throws Exception {
        soundOnly = true;
        int port = start(null);
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            String sdp = ask(s, "DESCRIBE rtsp://127.0.0.1:" + port + "/live RTSP/1.0\r\nCSeq: 1\r\n\r\n");
            assertTrue(sdp, sdp.startsWith("RTSP/1.0 503"));
        }
    }

    @Test
    public void pinOrDigestLetsIn() throws Exception {
        login = new Login(null, "2468", true);
        int port = start(null);
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            String url = "rtsp://127.0.0.1:" + port + "/live";
            String refused = ask(s, "DESCRIBE " + url + " RTSP/1.0\r\nCSeq: 1\r\n\r\n");
            assertTrue(refused, refused.startsWith("RTSP/1.0 401"));
            java.util.regex.Matcher n = java.util.regex.Pattern.compile("nonce=\"(\\w+)\"").matcher(refused);
            assertTrue(n.find());
            String ha1 = RtspServer.md5("frigate:Miroir:2468"), ha2 = RtspServer.md5("DESCRIBE:" + url);
            String response = RtspServer.md5(ha1 + ":" + n.group(1) + ":" + ha2);
            String ok = ask(s, "DESCRIBE " + url + " RTSP/1.0\r\nCSeq: 2\r\nAuthorization: Digest username=\"frigate\", realm=\"Miroir\", nonce=\""
                + n.group(1) + "\", uri=\"" + url + "\", response=\"" + response + "\"\r\n\r\n");
            assertTrue(ok, ok.startsWith("RTSP/1.0 200"));
        }
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            String ok = ask(s, "DESCRIBE rtsp://127.0.0.1:" + port + "/live?pin=2468 RTSP/1.0\r\nCSeq: 1\r\n\r\n");
            assertTrue(ok, ok.startsWith("RTSP/1.0 200"));
        }
    }

    @Test
    public void emptyPinLetsNoOneIn() throws Exception {
        login = new Login(null, "", true);
        int port = start(null);
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            String refused = ask(s, "DESCRIBE rtsp://127.0.0.1:" + port + "/live?pin= RTSP/1.0\r\nCSeq: 1\r\n\r\n");
            assertTrue(refused, refused.startsWith("RTSP/1.0 401"));
        }
    }

    @Test
    public void basicNeedsTheUserToo() {
        Login l = new Login("cam", "secret", false);
        String good = "Basic " + android.util.Base64.encodeToString("cam:secret".getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
        String wrongUser = "Basic " + android.util.Base64.encodeToString("admin:secret".getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
        assertTrue(RtspServer.credentialsOk(good, "DESCRIBE", l, "n"));
        assertFalse(RtspServer.credentialsOk(wrongUser, "DESCRIBE", l, "n"));
        assertFalse(RtspServer.credentialsOk("Digest username=\"cam\", nonce=\"other\", uri=\"x\", response=\"y\"", "DESCRIBE", l, "n"));
    }

    @Test
    public void transportChoices() {
        RtspServer.Transport udp = RtspServer.parseTransport("RTP/AVP;unicast;client_port=5000-5001");
        assertFalse(udp.tcp);
        assertEquals(5000, udp.first);
        assertEquals(5001, udp.second);
        RtspServer.Transport tcp = RtspServer.parseTransport("RTP/AVP/TCP;unicast;interleaved=2-3");
        assertTrue(tcp.tcp);
        assertEquals(2, tcp.first);
        RtspServer.Transport fallback = RtspServer.parseTransport("RTP/AVP;multicast, RTP/AVP/TCP;interleaved=0-1");
        assertTrue(fallback.tcp);
        assertTrue(RtspServer.parseTransport("RTP/AVP;multicast").multicast);
        assertEquals(1, RtspServer.trackOf("rtsp://h/live/trackID=1"));
        assertEquals("1234", RtspServer.pinIn("rtsp://h/live?pin=1234/trackID=0"));
        assertNull(RtspServer.pinIn("rtsp://h/live"));
    }

    @Test
    public void interleavedDataIsSkippedBetweenRequests() throws Exception {
        byte[] wire = ("$\u0001\u0000\u0003abcGET_PARAMETER rtsp://h/ RTSP/1.0\r\nCSeq: 9\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1);
        RtspServer.Request r = RtspServer.readRequest(new ByteArrayInputStream(wire));
        assertNotNull(r);
        assertEquals("GET_PARAMETER", r.method);
        assertEquals("9", r.cseq());
        Map<String, String> h = r.headers;
        assertEquals("9", h.get("cseq"));
    }

    @Test
    public void interleavedDataGoesToItsChannel() throws Exception {
        byte[] wire = ("$\u0003\u0000\u0003abcOPTIONS rtsp://h/ RTSP/1.0\r\nCSeq: 2\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1);
        int[] channel = {-1};
        byte[][] got = {null};
        RtspServer.Request r = RtspServer.readRequest(new ByteArrayInputStream(wire), (ch, data) -> { channel[0] = ch; got[0] = data; });
        assertEquals("OPTIONS", r.method);
        assertEquals(3, channel[0]);
        assertEquals("abc", new String(got[0], StandardCharsets.ISO_8859_1));
    }

    /** A Receiver Report with one block about {@code ssrc}. */
    private static byte[] receiverReport(int ssrc) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(32);
        b.put((byte) 0x81).put((byte) 201).putShort((short) 7).putInt(0x0badcafe).putInt(ssrc);
        return b.array();
    }

    private static int ssrcIn(String setup) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("ssrc=([0-9A-F]{8})").matcher(setup);
        assertTrue(setup, m.find());
        return (int) Long.parseLong(m.group(1), 16);
    }

    private static boolean logged(String line) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            for (com.miroir.core.ErrorReporter.AppError e : com.miroir.core.ErrorReporter.get().getRecentErrors()) {
                if (e.message.equals(line)) return true;
            }
            Thread.sleep(20);
        }
        return false;
    }

    @Test
    public void receiverReportsInTheConnectionAreRead() throws Exception {
        int port = start(null);
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            String url = "rtsp://127.0.0.1:" + port + "/live";
            ask(s, "DESCRIBE " + url + " RTSP/1.0\r\nCSeq: 1\r\n\r\n");
            String setup = ask(s, "SETUP " + url + "/trackID=0 RTSP/1.0\r\nCSeq: 2\r\nTransport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n\r\n");
            java.util.regex.Matcher session = java.util.regex.Pattern.compile("Session: (\\w+)").matcher(setup);
            assertTrue(session.find());
            ask(s, "PLAY " + url + " RTSP/1.0\r\nCSeq: 3\r\nSession: " + session.group(1) + "\r\n\r\n");
            byte[] rr = receiverReport(ssrcIn(setup));
            OutputStream out = s.getOutputStream();
            out.write(new byte[]{'$', 1, 0, (byte) rr.length});
            out.write(rr);
            out.flush();
            assertTrue(logged("RTSP client reports back (TCP)"));
        }
    }

    @Test
    public void receiverReportsOverUdpAreRead() throws Exception {
        int port = start(null);
        try (Socket s = new Socket("127.0.0.1", port); java.net.DatagramSocket udp = new java.net.DatagramSocket(0, java.net.InetAddress.getByName("127.0.0.1"))) {
            s.setSoTimeout(5000);
            String url = "rtsp://127.0.0.1:" + port + "/live";
            ask(s, "DESCRIBE " + url + " RTSP/1.0\r\nCSeq: 1\r\n\r\n");
            String setup = ask(s, "SETUP " + url + "/trackID=0 RTSP/1.0\r\nCSeq: 2\r\nTransport: RTP/AVP;unicast;client_port=" + udp.getLocalPort() + "-" + (udp.getLocalPort() + 1) + "\r\n\r\n");
            java.util.regex.Matcher ports = java.util.regex.Pattern.compile("server_port=(\\d+)-(\\d+)").matcher(setup);
            assertTrue(setup, ports.find());
            java.util.regex.Matcher session = java.util.regex.Pattern.compile("Session: (\\w+)").matcher(setup);
            assertTrue(session.find());
            ask(s, "PLAY " + url + " RTSP/1.0\r\nCSeq: 3\r\nSession: " + session.group(1) + "\r\n\r\n");
            byte[] rr = receiverReport(ssrcIn(setup));
            java.net.InetSocketAddress to = new java.net.InetSocketAddress("127.0.0.1", Integer.parseInt(ports.group(2)));
            // The reader starts with PLAY: a few tries in case it isn't there yet
            boolean read = false;
            for (int i = 0; i < 3 && !read; i++) {
                udp.send(new java.net.DatagramPacket(rr, rr.length, to));
                read = logged("RTSP client reports back (UDP)");
            }
            assertTrue(read);
        }
    }

    /** RFC 7798: H265/90000 with sprop-vps, -sps and -pps; ffmpeg plays it as hevc. */
    @Test
    public void servesH265ThatFfmpegDecodes() throws Exception {
        com.miroir.testing.HevcStream h = com.miroir.testing.HevcStream.load();
        com.miroir.core.CodecConfig config = com.miroir.core.CodecConfig.h265(h.vps, h.sps, h.pps);
        picture = new Hub.Video(config, 320, 240, config.codecString());
        int port = start(null);
        try (Socket s = new Socket("127.0.0.1", port)) {
            String d = ask(s, "DESCRIBE rtsp://127.0.0.1:" + port + "/ RTSP/1.0\r\nCSeq: 1\r\n\r\n");
            assertTrue(d, d.contains("a=rtpmap:96 H265/90000"));
            assertTrue(d, d.contains("sprop-vps=" + java.util.Base64.getEncoder().encodeToString(h.vps)));
            assertTrue(d, d.contains("sprop-sps=" + java.util.Base64.getEncoder().encodeToString(h.sps)));
            assertTrue(d, d.contains("sprop-pps=" + java.util.Base64.getEncoder().encodeToString(h.pps)));
        }
        org.junit.Assume.assumeTrue(com.miroir.testing.HevcStream.ffmpeg());
        java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean();
        Thread feed = new Thread(() -> {
            byte[] sets = config.annexB();
            long at = 1_000_000;
            for (int loop = 0; !done.get() && loop < 300; loop++) {
                for (int i = 0; i < h.frames.size() && !done.get(); i++) {
                    boolean key = h.keys.get(i);
                    video.publish(RawRecord.make(key ? sets : null, h.frames.get(i), at, key), key);
                    at += 33_333;
                    try { Thread.sleep(33); } catch (InterruptedException e) { return; }
                }
            }
        });
        feed.setDaemon(true);
        feed.start();
        try {
            String out = com.miroir.testing.HevcStream.run("ffmpeg", "-v", "error", "-xerror", "-rtsp_transport", "tcp",
                "-i", "rtsp://127.0.0.1:" + port + "/", "-map", "0:v:0", "-frames:v", "30", "-f", "framemd5", "-");
            int frames = 0;
            for (String line : out.split("\n")) if (!line.startsWith("#") && line.contains(",")) frames++;
            assertEquals(30, frames);
            String probe = com.miroir.testing.HevcStream.run("ffprobe", "-v", "error", "-rtsp_transport", "tcp",
                "-select_streams", "v:0", "-show_entries", "stream=codec_name", "-of", "default=nw=1:nk=1", "rtsp://127.0.0.1:" + port + "/");
            assertEquals("hevc", probe.trim());
        } finally {
            done.set(true);
            feed.join(2000);
        }
    }
}
