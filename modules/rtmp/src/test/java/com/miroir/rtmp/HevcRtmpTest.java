package com.miroir.rtmp;

import com.miroir.core.CodecConfig;
import com.miroir.core.Hub;
import com.miroir.core.Nals;
import com.miroir.core.Push;
import com.miroir.testing.HevcStream;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Proxy;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Enhanced RTMP: H.265 as FourCC hvc1, its sequence start carrying the hvcC record. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class HevcRtmpTest {
    /** The tags as an FLV file: ffmpeg reads them as hevc, every frame. */
    @Test
    public void enhancedFlvTagsDecodeAsHevc() throws Exception {
        HevcStream s = HevcStream.load();
        CodecConfig c = CodecConfig.h265(s.vps, s.sps, s.pps);
        byte[] seq = Flv.config(c);
        assertEquals(0x90, seq[0] & 0xff);
        assertEquals("hvc1", new String(seq, 1, 4, "US-ASCII"));
        ByteArrayOutputStream flv = new ByteArrayOutputStream();
        flv.write(new byte[]{'F', 'L', 'V', 1, 1, 0, 0, 0, 9, 0, 0, 0, 0});
        tag(flv, 18, 0, Flv.metadata(320, 240, 30, 0, 0, true));
        tag(flv, 9, 0, seq);
        Nals nals = new Nals();
        for (int i = 0; i < s.frames.size(); i++) {
            byte[] f = s.frames.get(i);
            byte[] body = Flv.frame(CodecConfig.H265, f, f.length, s.keys.get(i), nals);
            assertEquals(s.keys.get(i) ? 0x93 : 0xa3, body[0] & 0xff);
            tag(flv, 9, i * 33, body);
        }
        Assume.assumeTrue(HevcStream.ffmpeg());
        File file = File.createTempFile("enhanced", ".flv");
        try (FileOutputStream o = new FileOutputStream(file)) { o.write(flv.toByteArray()); }
        assertEquals("hevc", HevcStream.probeCodec(file));
        assertEquals(s.frames.size(), HevcStream.decodedFrames("-i", file.getPath()));
        file.delete();
    }

    private static void tag(ByteArrayOutputStream o, int type, int ms, byte[] body) {
        o.write(type);
        o.write(body.length >>> 16); o.write(body.length >>> 8); o.write(body.length);
        o.write(ms >>> 16); o.write(ms >>> 8); o.write(ms); o.write(ms >>> 24);
        o.write(0); o.write(0); o.write(0);
        o.write(body, 0, body.length);
        int size = 11 + body.length;
        o.write(size >>> 24); o.write(size >>> 16); o.write(size >>> 8); o.write(size);
    }

    /** The module pushing to FFmpeg listening as an RTMP server, which keeps hevc. */
    @Test
    public void ffmpegTakesAnH265Push() throws Exception {
        Assume.assumeTrue(HevcStream.ffmpeg());
        HevcStream s = HevcStream.load();
        File dir = Files.createTempDirectory("rtmp-hevc").toFile();
        int port;
        try (ServerSocket ss = new ServerSocket(0)) { port = ss.getLocalPort(); }
        Process server = new ProcessBuilder("ffmpeg", "-y", "-v", "error", "-listen", "1",
            "-i", "rtmp://127.0.0.1:" + port + "/live/secret", "-c", "copy", "-t", "1.5", "out.flv")
            .directory(dir).redirectErrorStream(true).redirectOutput(new File(dir, "server.txt")).start();
        Thread.sleep(800);
        RtmpTarget t = new RtmpTarget();
        assertTrue(t.takes("h265"));
        t.attach((Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "paused": case "soundOnly": return false;
                default: return null;
            }
        }));
        t.videoConfig(CodecConfig.h265(s.vps, s.sps, s.pps), 320, 240);
        t.start("rtmp://127.0.0.1:" + port + "/live", "secret");
        long end = System.currentTimeMillis() + 8000;
        while (t.state() != Push.State.LIVE && System.currentTimeMillis() < end) Thread.sleep(20);
        assertTrue("live: " + t.error(), t.state() == Push.State.LIVE);
        long start = System.nanoTime(), base = 5_000_000;
        for (int i = 0; i < 90; i++) {
            long pts = i * 1_000_000L / 30;
            byte[] f = s.frames.get(i % s.frames.size());
            t.videoFrame(f, f.length, base + pts, s.keys.get(i % s.frames.size()));
            long wait = pts / 1000 - (System.nanoTime() - start) / 1_000_000;
            if (wait > 0) Thread.sleep(wait);
        }
        server.waitFor(15, TimeUnit.SECONDS);
        t.stop();
        File out = new File(dir, "out.flv");
        assertEquals("hevc", HevcStream.probeCodec(out));
        assertTrue(HevcStream.decodedFrames("-i", out.getPath()) >= 30);
    }
}
