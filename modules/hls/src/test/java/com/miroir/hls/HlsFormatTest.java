package com.miroir.hls;

import com.miroir.core.Hub;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** A player's requests, answered the way the phone answers them, with the real fMP4 muxer. */
public class HlsFormatTest {
    private static final long FRAME_US = 33_333;
    private static final byte[] SPS = {0x67, 0x42, (byte) 0xc0, 0x1f}, PPS = {0x68, (byte) 0xce, 0x3c, (byte) 0x80};

    private final AtomicLong now = new AtomicLong(1000);
    private final AtomicInteger keyframesAsked = new AtomicInteger(), left = new AtomicInteger();
    private final HlsFormat hls = new HlsFormat(now::get);

    private Hub hub() {
        return (Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, args) -> {
            switch (m.getName()) {
                case "awaitVideo": return new Hub.Video(SPS, PPS, 320, 240, "avc1.42c01f");
                case "viewerJoined": return 7;
                case "viewerLeft": left.incrementAndGet(); return null;
                case "requestKeyframe": keyframesAsked.incrementAndGet(); return null;
                case "paused": return false;
                case "httpError":
                    ((Socket) args[0]).getOutputStream().write(("HTTP/1.1 " + args[1] + " x\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    return null;
                default: return null;
            }
        });
    }

    /** One request to the format, as the service hands it over; the whole answer. */
    private String get(ServerSocket server, String path, String query) throws Exception {
        try (Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket served = server.accept()) {
            Thread t = new Thread(() -> {
                try { hls.serve(path, served, Collections.emptyMap(), query); } catch (IOException ignored) {}
            });
            t.start();
            byte[] all = readAll(client.getInputStream());
            t.join();
            return new String(all, StandardCharsets.ISO_8859_1);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return o.toByteArray();
    }

    private void frames(int from, int count) {
        for (int i = from; i < from + count; i++) {
            boolean key = i % 60 == 0;
            byte[] f = {0, 0, 0, 1, (byte) (key ? 0x65 : 0x41), (byte) 0x88, (byte) i};
            hls.videoFrame(f, f.length, i * FRAME_US, key);
        }
    }

    private static String body(String answer) { return answer.substring(answer.indexOf("\r\n\r\n") + 4); }

    @Test
    public void aPlayerGetsPlaylistInitAndSegments() throws Exception {
        hls.attach(hub());
        hls.videoFormat(SPS, PPS, 320, 240);
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            // Nobody watches: nothing is kept
            frames(0, 200);
            assertEquals(0, hls.viewers());

            // The playlist waits for the first segment, which starts at the next keyframe
            String[] playlist = new String[1];
            Thread player = new Thread(() -> {
                try { playlist[0] = get(server, HlsFormat.PLAYLIST, "pin=1234&t=5"); } catch (Exception e) { throw new RuntimeException(e); }
            });
            player.start();
            while (hls.viewers() == 0) Thread.sleep(5);
            frames(200, 300);
            player.join();
            assertTrue(playlist[0], playlist[0].startsWith("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\n"));
            String p = body(playlist[0]);
            assertTrue(p, p.contains("#EXT-X-MAP:URI=\"live-init.mp4?run=0&pin=1234\"\n"));
            assertTrue(p, p.contains("\nlive.m4s?n=0&pin=1234\n"));

            String init = body(get(server, HlsFormat.INIT, "run=0&pin=1234"));
            assertEquals("ftyp", init.substring(4, 8));
            assertTrue(init.contains("moov") && init.contains("avcC"));
            String segment = body(get(server, HlsFormat.SEGMENT, "n=0&pin=1234"));
            assertEquals("moof", segment.substring(4, 8));
            assertTrue(get(server, HlsFormat.SEGMENT, "n=99").startsWith("HTTP/1.1 404"));

            // The player stops reading: let go, and the segments with it
            now.addAndGet(HlsFormat.GONE_MS);
            assertEquals(0, hls.viewers());
            assertEquals(1, left.get());
            assertTrue(get(server, HlsFormat.INIT, "run=0").startsWith("HTTP/1.1 404"));
        }
    }

    /** A player arriving asks for a keyframe: on a still screen the next one may be far off. */
    @Test
    public void aPlayerArrivingAsksForAKeyframe() throws Exception {
        hls.attach(hub());
        hls.videoFormat(SPS, PPS, 320, 240);
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            Thread player = new Thread(() -> {
                try { get(server, HlsFormat.PLAYLIST, ""); } catch (Exception e) { throw new RuntimeException(e); }
            });
            player.start();
            while (hls.viewers() == 0) Thread.sleep(5);
            long until = System.currentTimeMillis() + 2000;
            while (keyframesAsked.get() == 0 && System.currentTimeMillis() < until) Thread.sleep(5);
            assertTrue("no keyframe asked for", keyframesAsked.get() > 0);
            frames(0, 150);
            player.join();
        }
    }

    /** The phone turns: the player stays, the playlist marks the break and names the new init segment. */
    @Test
    public void aTurnIsADiscontinuityWithANewInit() throws Exception {
        hls.attach(hub());
        hls.videoFormat(SPS, PPS, 320, 240);
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            Thread player = new Thread(() -> {
                try { get(server, HlsFormat.PLAYLIST, ""); } catch (Exception e) { throw new RuntimeException(e); }
            });
            player.start();
            while (hls.viewers() == 0) Thread.sleep(5);
            frames(0, 150);
            player.join();

            hls.videoReplaced();
            hls.videoFormat(SPS, PPS, 240, 320);
            frames(180, 90);
            assertEquals("the player stays", 1, hls.viewers());
            assertEquals(0, left.get());
            String p = body(get(server, HlsFormat.PLAYLIST, ""));
            assertTrue(p, p.contains("#EXT-X-MAP:URI=\"live-init.mp4?run=0\"\n"));
            assertTrue(p, p.contains("#EXT-X-DISCONTINUITY\n#EXT-X-MAP:URI=\"live-init.mp4?run=1\"\n"));
            byte[] init = body(get(server, HlsFormat.INIT, "run=1")).getBytes(StandardCharsets.ISO_8859_1);
            int avc1 = new String(init, StandardCharsets.ISO_8859_1).indexOf("stsd") - 4 + 16;
            assertEquals(240, java.nio.ByteBuffer.wrap(init).getShort(avc1 + 8 + 24));
            assertEquals(320, java.nio.ByteBuffer.wrap(init).getShort(avc1 + 8 + 26));
        }
    }
}
