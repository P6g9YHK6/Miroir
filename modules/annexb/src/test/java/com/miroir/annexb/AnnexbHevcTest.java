package com.miroir.annexb;

import com.miroir.core.CodecConfig;
import com.miroir.core.Hub;
import com.miroir.core.RawRecord;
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
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Raw H.265 over HTTP: records in Annex B, VPS, SPS and PPS before each keyframe, the codec in a header. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AnnexbHevcTest {
    @Test
    public void rawH265DecodesAsHevc() throws Exception {
        HevcStream s = HevcStream.load();
        CodecConfig config = CodecConfig.h265(s.vps, s.sps, s.pps);
        Hub hub = (Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, args) -> {
            switch (m.getName()) {
                case "awaitVideo": return new Hub.Video(config, 320, 240, config.codecString());
                case "paused": return false;
                case "viewerJoined": return 1;
                default: return null;
            }
        });
        AnnexbFormat raw = new AnnexbFormat();
        assertTrue(raw.takes("h265"));
        raw.attach(hub);
        raw.videoConfig(config, 320, 240);
        byte[] http;
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket served = server.accept()) {
            Thread serving = new Thread(() -> {
                try { raw.serve("/video.h264", served, Collections.<String, String>emptyMap(), ""); } catch (IOException ignored) {}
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
            for (int i = 0; i < 200 && raw.viewers() == 0; i++) Thread.sleep(10);
            for (int i = 0; i < s.frames.size(); i++) {
                byte[] f = s.frames.get(i);
                raw.videoFrame(f, f.length, i * 33_333L, s.keys.get(i));
                Thread.sleep(2);
            }
            Thread.sleep(200);
            raw.closeAll();
            serving.join(3000);
            reading.join(3000);
            http = all.toByteArray();
        }
        String text = new String(http, StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("X-Video-Codec: hvc1.1.6.L60.90\r\n"));
        int at = text.indexOf("\r\n\r\n") + 4;
        ByteArrayOutputStream annexB = new ByteArrayOutputStream();
        int records = 0;
        while (at + RawRecord.HEADER <= http.length) {
            int size = ByteBuffer.wrap(http, at, 4).getInt();
            boolean key = http[at + 4] == 1;
            if (records == 0) {
                assertTrue("a keyframe first", key);
                assertEquals("its VPS in front", 0x40, http[at + RawRecord.HEADER + 4] & 0xff);
            }
            annexB.write(http, at + RawRecord.HEADER, size);
            at += RawRecord.HEADER + size;
            records++;
        }
        assertEquals(s.frames.size(), records);
        Assume.assumeTrue(HevcStream.ffmpeg());
        File f = File.createTempFile("raw", ".h265");
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(annexB.toByteArray()); }
        assertEquals(s.frames.size(), HevcStream.decodedFrames("-f", "hevc", "-i", f.getPath()));
        f.delete();
    }
}
