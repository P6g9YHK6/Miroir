package com.miroir.whip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.miroir.core.AuthLimiter;
import com.miroir.core.ErrorReporter;
import com.miroir.core.FanOut;
import com.miroir.core.Hub;
import com.miroir.core.Login;
import com.miroir.core.Modules;
import com.miroir.core.Push;
import com.miroir.core.Rtsp;
import com.miroir.rtp.RtpFormat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhipTargetTest {

    @Test public void declaresWhatItSends() {
        WhipTarget w = new WhipTarget();
        assertEquals("whip", w.id());
        assertEquals("whip_label", w.title(org.robolectric.RuntimeEnvironment.getApplication()));
        assertEquals(Arrays.asList("h264", "opus"), w.plays().get("rtp"));
        assertEquals(Arrays.asList("rtp"), w.needs());
        assertFalse(w.throughAccess());
        assertTrue(w.worksWith().get(0).tested);
        assertEquals(Push.State.OFF, w.state());
    }

    /** Refused, it says why and tries again later, without the token in the log. */
    @Test public void aRefusalIsRetriedAndTheTokenStaysOut() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        try (ServerSocket server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            Thread t = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket c = server.accept()) {
                        InputStream in = c.getInputStream();
                        byte[] b = new byte[65536];
                        in.read(b);
                        posts.incrementAndGet();
                        OutputStream os = c.getOutputStream();
                        os.write("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                        os.flush();
                    } catch (Exception ignored) {
                        // closed
                    }
                }
            });
            t.setDaemon(true);
            t.start();
            WhipTarget w = new WhipTarget();
            Modules.install(Arrays.asList(new RtpFormat(), w));
            w.start("http://127.0.0.1:" + server.getLocalPort() + "/whip", "TopSecretToken", feed());
            long end = System.currentTimeMillis() + 5000;
            while (w.state() != Push.State.RETRYING && System.currentTimeMillis() < end) Thread.sleep(20);
            assertEquals(Push.State.RETRYING, w.state());
            assertEquals("HTTP 401", w.error());
            w.stop();
            assertEquals(Push.State.OFF, w.state());
            assertEquals(1, posts.get());
        }
        for (ErrorReporter.AppError e : ErrorReporter.get().getRecentErrors()) {
            assertFalse(e.message.contains("TopSecretToken"));
            assertFalse(String.valueOf(e.detail).contains("TopSecretToken"));
        }
    }

    @Test public void noUrlNoConnection() throws Exception {
        WhipTarget w = new WhipTarget();
        w.start("not a url", "", feed());
        long end = System.currentTimeMillis() + 3000;
        while (w.state() != Push.State.RETRYING && System.currentTimeMillis() < end) Thread.sleep(20);
        assertEquals("Not a valid URL", w.error());
        w.stop();
    }

    private static Rtsp.Feed feed() {
        byte[] sps = {0x67, 0x42, (byte) 0xc0, 0x1f}, pps = {0x68, (byte) 0xce, 0x3c, (byte) 0x80};
        FanOut video = new FanOut(30, null), audio = new FanOut(50, null);
        return new Rtsp.Feed() {
            @Override public boolean live() { return true; }
            @Override public Hub.Video awaitVideo(long ms) { return new Hub.Video(sps, pps, 640, 360, "avc1.42c01f"); }
            @Override public int fps() { return 30; }
            @Override public String audioCodec() { return "opus"; }
            @Override public int audioRate() { return 48000; }
            @Override public int audioChannels() { return 2; }
            @Override public FanOut videoFeed() { return video; }
            @Override public FanOut audioFeed() { return audio; }
            @Override public Login login() { return null; }
            @Override public AuthLimiter limiter() { return null; }
            @Override public int viewerIn(String address, Map<String, String> headers) { return 1; }
            @Override public void viewerOut(int id) {}
            @Override public void viewersChanged() {}
            @Override public boolean soundOnly() { return false; }
        };
    }
}
