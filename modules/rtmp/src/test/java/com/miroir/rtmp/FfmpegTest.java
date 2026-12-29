package com.miroir.rtmp;

import com.miroir.core.Hub;
import com.miroir.core.Nals;
import com.miroir.core.Push;
import com.miroir.core.SoundTrack;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Proxy;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertTrue;

/**
 * The module pushing real H.264 and AAC, made by FFmpeg, to FFmpeg listening as the server; then
 * ffprobe reads what it kept. Off unless RTMP_FFMPEG=1, with ffmpeg and ffprobe installed:
 * RTMP_FFMPEG=1 ./gradlew :modules:rtmp:testDebugUnitTest --tests '*FfmpegTest*'
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FfmpegTest {
    private static String run(File dir, String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(dir).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        p.waitFor(60, TimeUnit.SECONDS);
        return out;
    }

    @Test
    public void ffmpegTakesThePlainStream() throws Exception { push(false); }

    @Test
    public void ffmpegTakesTheStreamOverTls() throws Exception { push(true); }

    private void push(boolean tls) throws Exception {
        Assume.assumeTrue(System.getenv("RTMP_FFMPEG") != null);
        File dir = Files.createTempDirectory("rtmp").toFile();
        // Three seconds of picture with an access unit delimiter before each frame, and of sound in ADTS
        run(dir, "ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "testsrc=size=320x240:rate=30", "-t", "3",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-profile:v", "baseline", "-bf", "0", "-g", "30", "-x264-params", "aud=1", "-f", "h264", "v.h264");
        run(dir, "ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100", "-t", "3",
            "-ac", "2", "-c:a", "aac", "-f", "adts", "a.aac");
        int port;
        try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        // FFmpeg can't listen for rtmps: TLS ends in front of it, in a proxy of this test's
        int ffmpegPort = port;
        if (tls) {
            try (ServerSocket s = new ServerSocket(0)) { ffmpegPort = s.getLocalPort(); }
            run(dir, "keytool", "-genkeypair", "-keystore", "ks.p12", "-storetype", "PKCS12", "-storepass", "secret1",
                "-alias", "a", "-keyalg", "RSA", "-dname", "CN=localhost", "-validity", "1");
            tlsProxy(new File(dir, "ks.p12"), port, ffmpegPort);
        }
        Process server = new ProcessBuilder("ffmpeg", "-y", "-v", "error", "-listen", "1",
            "-i", "rtmp://127.0.0.1:" + ffmpegPort + "/live/secret", "-c", "copy", "-t", "2.5", "out.flv")
            .directory(dir).redirectErrorStream(true).redirectOutput(new File(dir, "server.txt")).start();
        Thread.sleep(800);

        if (tls) RtmpSession.tls = trustAll();
        RtmpTarget t = new RtmpTarget(0);
        SoundTrack[] aac = new SoundTrack[1];
        List<byte[]> sound = adts(Files.readAllBytes(new File(dir, "a.aac").toPath()), aac);
        t.attach((Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "paused": case "soundOnly": return false;
                default: return null;
            }
        }));
        List<byte[]> frames = accessUnits(Files.readAllBytes(new File(dir, "v.h264").toPath()));
        byte[][] ps = parameterSets(frames.get(0));
        t.videoFormat(ps[0], ps[1], 320, 240);
        t.start((tls ? "rtmps" : "rtmp") + "://127.0.0.1:" + port + "/live", "secret");
        long end = System.currentTimeMillis() + 8000;
        while (t.state() != Push.State.LIVE && System.currentTimeMillis() < end) Thread.sleep(20);
        assertTrue("live: " + t.error() + " " + read(dir, "server.txt"), t.state() == Push.State.LIVE);
        // As the encoders would: frames and packets in time, from a clock that doesn't start at 0
        long start = System.nanoTime(), base = 5_000_000;
        int a = 0;
        for (int i = 0; i < frames.size(); i++) {
            long pts = i * 1_000_000L / 30;
            while (a < sound.size() && a * 1024L * 1_000_000 / 44100 <= pts) {
                t.soundPacket(aac[0], sound.get(a), 1024, base + a * 1024L * 1_000_000 / 44100);
                a++;
            }
            byte[] f = frames.get(i);
            t.videoFrame(f, f.length, base + pts, (f[4] & 0x1f) == 9 && containsIdr(f));
            long wait = pts / 1000 - (System.nanoTime() - start) / 1_000_000;
            if (wait > 0) Thread.sleep(wait);
        }
        server.waitFor(15, TimeUnit.SECONDS);
        t.stop();
        RtmpSession.tls = null;
        String probe = run(dir, "ffprobe", "-v", "error", "-count_frames", "-show_entries", "stream=codec_name,nb_read_frames",
            "-of", "csv=p=0", "out.flv");
        assertTrue(probe + read(dir, "server.txt"), probe.contains("h264,") && probe.contains("aac,"));
        for (String line : probe.trim().split("\n")) {
            int n = Integer.parseInt(line.split(",")[1].trim());
            assertTrue(probe, n >= 30);
        }
    }

    /** Takes one TLS connection on {@code port} and passes it on, decrypted, to {@code to}. */
    private static void tlsProxy(File keystore, int port, int to) throws Exception {
        java.security.KeyStore ks = java.security.KeyStore.getInstance("PKCS12");
        try (java.io.InputStream in = new java.io.FileInputStream(keystore)) { ks.load(in, "secret1".toCharArray()); }
        javax.net.ssl.KeyManagerFactory kmf = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, "secret1".toCharArray());
        javax.net.ssl.SSLContext c = javax.net.ssl.SSLContext.getInstance("TLS");
        c.init(kmf.getKeyManagers(), null, null);
        ServerSocket server = c.getServerSocketFactory().createServerSocket(port, 1, java.net.InetAddress.getLoopbackAddress());
        Thread t = new Thread(() -> {
            try (ServerSocket ss = server; java.net.Socket a = ss.accept(); java.net.Socket b = new java.net.Socket("127.0.0.1", to)) {
                Thread back = new Thread(() -> copy(b, a));
                back.start();
                copy(a, b);
                back.join();
            } catch (Exception ignored) {
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static void copy(java.net.Socket from, java.net.Socket to) {
        try {
            byte[] buf = new byte[16384];
            for (int n; (n = from.getInputStream().read(buf)) > 0; ) to.getOutputStream().write(buf, 0, n);
            to.shutdownOutput();
        } catch (Exception ignored) {
        }
    }

    private static String read(File dir, String name) throws Exception {
        File f = new File(dir, name);
        return f.exists() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "";
    }

    private static javax.net.ssl.SSLSocketFactory trustAll() throws Exception {
        javax.net.ssl.SSLContext c = javax.net.ssl.SSLContext.getInstance("TLS");
        c.init(null, new javax.net.ssl.TrustManager[]{new javax.net.ssl.X509TrustManager() {
            @Override public void checkClientTrusted(java.security.cert.X509Certificate[] x, String a) {}
            @Override public void checkServerTrusted(java.security.cert.X509Certificate[] x, String a) {}
            @Override public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
        }}, null);
        return c.getSocketFactory();
    }

    private static boolean containsIdr(byte[] f) {
        Nals n = new Nals();
        int c = n.scan(f, 0, f.length);
        for (int i = 0; i < c; i++) if ((f[n.start(i)] & 0x1f) == 5) return true;
        return false;
    }

    /** Annex B cut at each access unit delimiter. */
    private static List<byte[]> accessUnits(byte[] b) {
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i + 4 < b.length; i++) {
            if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 0 && b[i + 3] == 1 && (b[i + 4] & 0x1f) == 9) at.add(i);
        }
        List<byte[]> out = new ArrayList<>();
        for (int k = 0; k < at.size(); k++) {
            int e = k + 1 < at.size() ? at.get(k + 1) : b.length;
            out.add(java.util.Arrays.copyOfRange(b, at.get(k), e));
        }
        return out;
    }

    private static byte[][] parameterSets(byte[] f) {
        byte[][] out = new byte[2][];
        for (byte[] nal : Nals.units(f, 0, f.length)) {
            if ((nal[0] & 0x1f) == 7) out[0] = nal;
            if ((nal[0] & 0x1f) == 8) out[1] = nal;
        }
        return out;
    }

    /** Raw AAC frames, and the track their ADTS headers describe. */
    private static List<byte[]> adts(byte[] b, SoundTrack[] track) {
        List<byte[]> out = new ArrayList<>();
        int i = 0;
        while (i + 7 <= b.length) {
            int len = ((b[i + 3] & 3) << 11) | ((b[i + 4] & 0xff) << 3) | ((b[i + 5] & 0xff) >> 5);
            int header = (b[i + 1] & 1) == 1 ? 7 : 9;
            if (track[0] == null) {
                int profile = ((b[i + 2] & 0xff) >> 6) + 1, rate = ((b[i + 2] & 0xff) >> 2) & 0xf,
                    ch = ((b[i + 2] & 1) << 2) | ((b[i + 3] & 0xff) >> 6);
                byte[] asc = {(byte) ((profile << 3) | (rate >> 1)), (byte) (((rate & 1) << 7) | (ch << 3))};
                track[0] = new SoundTrack("aac", 44100, ch, asc);
            }
            out.add(java.util.Arrays.copyOfRange(b, i + header, i + len));
            i += len;
        }
        return out;
    }
}
