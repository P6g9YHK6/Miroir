package com.miroir.plugin.srt;

import com.miroir.core.CodecConfig;
import com.miroir.core.Hub;
import com.miroir.core.Push;
import com.miroir.testing.HevcStream;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** H.265 in SRT's MPEG-TS: stream type 0x24, VPS, SPS and PPS before each keyframe. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SrtHevcTest {
    @Test
    public void tsInH265DecodesAsHevc() throws Exception {
        HevcStream s = HevcStream.load();
        CodecConfig c = CodecConfig.h265(s.vps, s.sps, s.pps);
        Ts ts = new Ts();
        ByteArrayOutputStream all = new ByteArrayOutputStream(), out = new ByteArrayOutputStream();
        for (int i = 0; i < s.frames.size(); i++) {
            out.reset();
            byte[] f = s.frames.get(i);
            ts.video(f, f.length, 90_000 + i * 3000L, s.keys.get(i), c, out);
            out.writeTo(all);
        }
        byte[] b = all.toByteArray();
        boolean type24 = false;
        for (int i = 0; i + 4 < b.length; i++) {
            if (b[i] == 0x24 && (b[i + 1] & 0x1f) == 0x01 && b[i + 2] == 0x00) type24 = true;
        }
        assertTrue("the PMT names stream type 0x24", type24);
        assumeTrue(HevcStream.ffmpeg());
        File f = File.createTempFile("hevc", ".ts");
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); }
        assertEquals("hevc", HevcStream.probeCodec(f));
        assertEquals(s.frames.size(), HevcStream.decodedFrames("-i", f.getPath()));
        f.delete();
    }

    /** The target pushing H.265 to FFmpeg listening for SRT, which keeps hevc. */
    @Test
    public void ffmpegGetsAnH265Push() throws Exception {
        assumeTrue(HevcStream.ffmpeg());
        HevcStream h = HevcStream.load();
        File dir = Files.createTempDirectory("srt-hevc").toFile();
        int port;
        try (java.net.DatagramSocket free = new java.net.DatagramSocket()) { port = free.getLocalPort(); }
        File got = new File(dir, "got.ts");
        Process listener = new ProcessBuilder("ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-timeout", "15000000",
            "-i", "srt://127.0.0.1:" + port + "?mode=listener", "-c", "copy", "-f", "mpegts", got.getPath())
            .directory(dir).redirectErrorStream(true).redirectOutput(new File(dir, "listener.txt")).start();
        Thread.sleep(800);
        assumeTrue("FFmpeg without SRT", listener.isAlive());
        Hub hub = (Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, a) -> {
            Class<?> r = m.getReturnType();
            if (r == boolean.class) return false;
            if (r == int.class) return 0;
            if (r == long.class) return 0L;
            return null;
        });
        Sender s = new Sender("srt://127.0.0.1:" + port, "", SrtUrl.parse("srt://127.0.0.1:" + port, "publish:test", null), hub);
        s.start();
        long end = System.currentTimeMillis() + 5000;
        while (s.state() != Push.State.LIVE && System.currentTimeMillis() < end) Thread.sleep(20);
        assertEquals("SRT: " + s.error(), Push.State.LIVE, s.state());
        s.videoConfig(CodecConfig.h265(h.vps, h.sps, h.pps));
        long startNs = System.nanoTime();
        for (int i = 0; i < 60; i++) {
            long ptsUs = i * 1_000_000L / 30;
            while ((System.nanoTime() - startNs) / 1000 < ptsUs) Thread.sleep(1);
            byte[] fr = h.frames.get(i % h.frames.size());
            s.videoFrame(fr, fr.length, ptsUs, h.keys.get(i % h.frames.size()));
        }
        Thread.sleep(500);
        s.stop();
        assertTrue("FFmpeg didn't finish", listener.waitFor(20, TimeUnit.SECONDS));
        assertEquals("hevc", HevcStream.probeCodec(got));
        assertTrue(HevcStream.decodedFrames("-i", got.getPath()) >= 50);
    }
}
