package com.miroir.annexb;

import com.miroir.core.Hub;
import com.miroir.core.RawRecord;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

/** The phone turns while the page decodes /video.h264 itself: the same connection goes on with the new SPS and PPS. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AnnexbTurnTest {
    private static final byte[] SPS = {0x67, 0x42, (byte) 0xc0, 0x1f, 0x01}, PPS = {0x68, (byte) 0xce, 0x3c, (byte) 0x80};
    private static final byte[] TURNED = {0x67, 0x42, (byte) 0xc0, 0x1f, 0x02};

    private static Hub hub() {
        return (Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, args) -> {
            switch (m.getName()) {
                case "awaitVideo": return new Hub.Video(SPS, PPS, 320, 240, "avc1.42c01f");
                case "paused": return false;
                case "viewerJoined": return 1;
                default: return null;
            }
        });
    }

    private static byte[] frame(boolean key, int n) {
        return new byte[]{0, 0, 0, 1, (byte) (key ? 0x65 : 0x41), (byte) 0x88, (byte) n};
    }

    @Test
    public void aTurnGoesOnInTheSameStream() throws Exception {
        AnnexbFormat annexb = new AnnexbFormat();
        annexb.attach(hub());
        annexb.videoConfig(com.miroir.core.CodecConfig.h264(SPS, PPS), 320, 240);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket served = server.accept()) {
            Thread serving = new Thread(() -> {
                try { annexb.serve("/video.h264", served, Collections.<String, String>emptyMap(), ""); } catch (IOException ignored) {}
            });
            serving.start();
            Thread reading = new Thread(() -> {
                try (InputStream in = client.getInputStream()) {
                    byte[] b = new byte[8192];
                    for (int n; (n = in.read(b)) > 0; ) all.write(b, 0, n);
                } catch (IOException ignored) {}
            });
            reading.start();
            for (int i = 0; i < 200 && annexb.viewers() == 0; i++) Thread.sleep(10);

            byte[] k = frame(true, 0), p = frame(false, 1);
            annexb.videoFrame(k, k.length, 1_000_000, true);
            annexb.videoFrame(p, p.length, 1_033_333, false);
            Thread.sleep(100);
            annexb.videoReplaced();
            annexb.videoConfig(com.miroir.core.CodecConfig.h264(TURNED, PPS), 240, 320);
            byte[] early = frame(false, 2), k2 = frame(true, 3), p2 = frame(false, 4);
            annexb.videoFrame(early, early.length, 1_400_000, false);
            annexb.videoFrame(k2, k2.length, 1_433_333, true);
            annexb.videoFrame(p2, p2.length, 1_466_666, false);
            Thread.sleep(200);
            assertEquals("still connected", 1, annexb.viewers());
            annexb.closeAll();
            serving.join(3000);
            reading.join(3000);
        }
        byte[] http = all.toByteArray();
        int body = new String(http, StandardCharsets.ISO_8859_1).indexOf("\r\n\r\n") + 4;
        ByteBuffer b = ByteBuffer.wrap(http, body, http.length - body);
        List<byte[]> records = new ArrayList<>();
        List<Long> times = new ArrayList<>();
        while (b.remaining() >= RawRecord.HEADER) {
            int size = b.getInt();
            b.get();
            times.add(b.getLong());
            byte[] d = new byte[size];
            b.get(d);
            records.add(d);
        }
        assertEquals(Arrays.asList(1_000_000L, 1_033_333L, 1_433_333L, 1_466_666L), times);
        byte[] k2 = frame(true, 3);
        assertArrayEquals("the new keyframe with the new SPS and PPS in front",
            RawRecord.withStartCodes(TURNED, PPS, Arrays.copyOfRange(k2, 4, k2.length)), records.get(2));
    }
}
