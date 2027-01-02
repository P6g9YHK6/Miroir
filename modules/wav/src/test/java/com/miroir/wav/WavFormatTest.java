package com.miroir.wav;

import com.miroir.core.Hub;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WavFormatTest {
    private final AtomicInteger changes = new AtomicInteger();

    private Hub hub() {
        return (Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, args) -> {
            switch (m.getName()) {
                case "recording": return new Hub.Recording(48000, 2, 16);
                case "viewersChanged": changes.incrementAndGet(); return null;
                default: return null;
            }
        });
    }

    /** A listener gets the recording's format in the headers, then the samples as they come. */
    @Test(timeout = 10_000)
    public void headersThenSamples() throws Exception {
        WavFormat wav = new WavFormat();
        wav.attach(hub());
        assertFalse(wav.wantsSound());
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort())) {
            Socket served = server.accept();
            Thread t = new Thread(() -> {
                try { wav.serve("/audio", served, Collections.emptyMap(), null); } catch (Exception ignored) {}
            });
            t.start();
            InputStream in = client.getInputStream();
            String head = head(in);
            assertTrue(head, head.startsWith("HTTP/1.1 200 OK\r\n"));
            assertTrue(head.contains("X-Audio-SampleRate: 48000\r\n"));
            assertTrue(head.contains("X-Audio-Channels: 2\r\n"));
            assertTrue(head.contains("X-Audio-Bits: 16\r\n"));

            while (!wav.wantsSound()) Thread.sleep(5);
            assertEquals(1, wav.viewers());
            byte[] pcm = {1, 2, 3, 4, 5, 6, 7, 8};
            wav.samples(pcm);
            byte[] got = new byte[pcm.length];
            for (int n = 0; n < got.length; ) n += in.read(got, n, got.length - n);
            assertArrayEquals(pcm, got);

            wav.closeAll();
            t.join(5000);
            assertEquals(0, wav.viewers());
            assertTrue("the service heard of the listener", changes.get() > 0);
        }
    }

    private static String head(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        while (!b.toString(StandardCharsets.ISO_8859_1.name()).endsWith("\r\n\r\n")) {
            int c = in.read();
            if (c < 0) break;
            b.write(c);
        }
        return b.toString(StandardCharsets.ISO_8859_1.name());
    }
}
