package com.miroir.plugin.srt;

import com.miroir.core.Hub;
import com.miroir.core.Push;
import com.miroir.core.SoundTrack;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * Pushes three seconds of H.264 and AAC to FFmpeg listening for SRT (libsrt), then reads what it
 * got. Runs only where ffmpeg and ffprobe can (SRT, x264 and AAC built in).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SrtLiveTest {
    private static boolean run(File dir, String... cmd) throws Exception {
        try {
            Process p = new ProcessBuilder(cmd).directory(dir).redirectErrorStream(true).redirectOutput(new File(dir, "log.txt")).start();
            return p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    /** Annex B split into frames, each with the parameter sets before it. */
    static List<byte[]> frames(byte[] b) {
        List<Integer> starts = new ArrayList<>();
        for (int i = 0; i + 3 < b.length; i++) if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1) starts.add(i > 0 && b[i - 1] == 0 ? i - 1 : i);
        List<byte[]> out = new ArrayList<>();
        int from = 0;
        for (int n = 0; n < starts.size(); n++) {
            int at = starts.get(n), header = b[at + (b[at + 2] == 1 ? 3 : 4)] & 0x1F;
            int end = n + 1 < starts.size() ? starts.get(n + 1) : b.length;
            if (header == 1 || header == 5) {
                out.add(java.util.Arrays.copyOfRange(b, from, end));
                from = end;
            }
        }
        return out;
    }

    static byte[] nal(byte[] frame, int type) {
        List<byte[]> nals = new ArrayList<>();
        int i = 0;
        while (i + 3 < frame.length) {
            if (frame[i] == 0 && frame[i + 1] == 0 && frame[i + 2] == 1) {
                int s = i + 3, e = s;
                while (e + 3 <= frame.length && !(frame[e] == 0 && frame[e + 1] == 0 && (frame[e + 2] == 1 || (e + 3 < frame.length && frame[e + 2] == 0 && frame[e + 3] == 1)))) e++;
                if (e + 3 > frame.length) e = frame.length;
                if ((frame[s] & 0x1F) == type) return java.util.Arrays.copyOfRange(frame, s, e);
                i = e;
            } else {
                i++;
            }
        }
        return null;
    }

    @Test
    public void ffmpegGetsTheStream() throws Exception {
        File dir = Files.createTempDirectory("srt").toFile();
        assumeTrue(run(dir, "ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc=size=320x240:rate=30", "-t", "3",
            "-pix_fmt", "yuv420p", "-c:v", "libx264", "-profile:v", "baseline", "-x264-params", "keyint=30", "-f", "h264", "v.h264"));
        assumeTrue(run(dir, "ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
            "-t", "3", "-ac", "2", "-c:a", "aac", "-f", "adts", "a.aac"));
        int port;
        try (java.net.DatagramSocket free = new java.net.DatagramSocket()) { port = free.getLocalPort(); }
        File got = new File(dir, "got.ts");
        Process listener;
        try {
            listener = new ProcessBuilder("ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-timeout", "15000000",
                "-i", "srt://127.0.0.1:" + port + "?mode=listener", "-c", "copy", "-f", "mpegts", got.getPath())
                .directory(dir).redirectErrorStream(true).redirectOutput(new File(dir, "listener.txt")).start();
        } catch (java.io.IOException e) {
            assumeTrue(false);
            return;
        }
        Thread.sleep(800);
        assumeTrue("FFmpeg without SRT", listener.isAlive());

        List<byte[]> video = frames(Files.readAllBytes(new File(dir, "v.h264").toPath()));
        byte[] adts = Files.readAllBytes(new File(dir, "a.aac").toPath());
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
        s.videoFormat(nal(video.get(0), 7), nal(video.get(0), 8));

        // AAC LC, 48 kHz, stereo
        SoundTrack track = new SoundTrack("aac", 48000, 2, new byte[]{0x11, (byte) 0x90});
        long startNs = System.nanoTime();
        int a = 0;
        long audioUs = 0;
        for (int f = 0; f < video.size(); f++) {
            long ptsUs = f * 1_000_000L / 30;
            while ((System.nanoTime() - startNs) / 1000 < ptsUs) Thread.sleep(1);
            byte[] fr = video.get(f);
            s.videoFrame(fr, fr.length, ptsUs, nal(fr, 5) != null);
            // The sound up to this frame, without its ADTS headers
            while (audioUs <= ptsUs && a + 7 <= adts.length) {
                int len = ((adts[a + 3] & 3) << 11) | ((adts[a + 4] & 0xFF) << 3) | ((adts[a + 5] & 0xFF) >> 5);
                s.soundPacket(track, java.util.Arrays.copyOfRange(adts, a + 7, a + len), audioUs);
                a += len;
                audioUs += 1024 * 1_000_000L / 48000;
            }
        }
        Thread.sleep(500);
        s.stop();
        assertTrue("FFmpeg didn't finish", listener.waitFor(20, TimeUnit.SECONDS));

        Process probe = new ProcessBuilder("ffprobe", "-v", "error", "-count_frames", "-show_entries", "stream=codec_name,nb_read_frames",
            "-of", "csv=p=0", got.getPath()).redirectErrorStream(true).start();
        String said = new String(probe.getInputStream().readAllBytes()).trim();
        probe.waitFor(30, TimeUnit.SECONDS);
        assertTrue(said, said.contains("h264"));
        assertTrue(said, said.contains("aac"));
        for (String line : said.split("\n")) {
            String[] p = line.split(",");
            if (p[0].equals("h264")) assertTrue(said, Integer.parseInt(p[1].trim()) >= video.size() - 5);
        }
    }
}
