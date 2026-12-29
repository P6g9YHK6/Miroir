package com.miroir.mp4;

import com.miroir.core.CodecConfig;
import com.miroir.core.Hub;
import com.miroir.core.SoundTrack;
import com.miroir.testing.HevcStream;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** /video.mp4 and /live.mp4 in H.265: hvc1 with hvcC, which ffmpeg decodes. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class Mp4HevcTest {
    @Test
    public void videoMp4InH265DecodesAsHevc() throws Exception { serves("/video.mp4"); }

    @Test
    public void liveMp4InH265DecodesAsHevc() throws Exception { serves("/live.mp4"); }

    private static void serves(String path) throws Exception {
        Assume.assumeTrue(HevcStream.ffmpeg());
        HevcStream s = HevcStream.load();
        CodecConfig config = CodecConfig.h265(s.vps, s.sps, s.pps);
        Hub.Video video = new Hub.Video(config, 320, 240, config.codecString());
        SoundTrack opus = new SoundTrack("opus", 48_000, 2, null);
        Hub hub = (Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, args) -> {
            switch (m.getName()) {
                case "awaitVideo": return video;
                case "sound": return opus;
                case "paused": return false;
                case "viewerJoined": return 1;
                default: return null;
            }
        });
        Mp4Format mp4 = new Mp4Format();
        assertTrue(mp4.takes("h265"));
        assertTrue(mp4.carries(path).contains("h265"));
        mp4.attach(hub);
        mp4.videoConfig(config, 320, 240);
        byte[] got;
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket served = server.accept()) {
            Thread serving = new Thread(() -> {
                try { mp4.serve(path, served, Collections.<String, String>emptyMap(), "t=1"); } catch (IOException ignored) {}
            });
            serving.start();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            Thread reading = new Thread(() -> {
                try (InputStream in = client.getInputStream()) {
                    byte[] b = new byte[8192];
                    for (int n; (n = in.read(b)) > 0; ) all.write(b, 0, n);
                } catch (IOException ignored) {}
            });
            reading.start();
            for (int i = 0; i < 200 && mp4.viewers() == 0; i++) Thread.sleep(10);
            assertEquals(1, mp4.viewers());
            for (int i = 0; i < s.frames.size(); i++) {
                byte[] f = s.frames.get(i);
                mp4.videoFrame(f, f.length, 1_000_000L + i * 33_333L, s.keys.get(i));
                Thread.sleep(2);
            }
            Thread.sleep(200);
            mp4.closeAll();
            serving.join(3000);
            reading.join(3000);
            byte[] http = all.toByteArray();
            String text = new String(http, StandardCharsets.ISO_8859_1);
            got = Arrays.copyOfRange(http, text.indexOf("\r\n\r\n") + 4, http.length);
        }
        File f = File.createTempFile("served", ".mp4");
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(got); }
        assertEquals("hevc", HevcStream.probeCodec(f));
        // Each frame leaves once the next comes: the last one stays
        int frames = HevcStream.decodedFrames("-i", f.getPath());
        assertTrue("decoded " + frames, frames >= s.frames.size() - 1);
        f.delete();
    }
}
