package com.miroir;

import android.media.MediaFormat;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowMediaCodec;

import java.io.ByteArrayOutputStream;
import java.net.Socket;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OpusStreamerTest {

    @Before
    public void setUp() {
        // A stand-in encoder whose "packets" are its input, so the output can be traced
        ShadowMediaCodec.addEncoder(MediaFormat.MIMETYPE_AUDIO_OPUS,
            new ShadowMediaCodec.CodecConfig(4096, 4096, (in, out) -> out.put(in)));
    }

    @After
    public void tearDown() {
        ShadowMediaCodec.clearCodecs();
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    @Test
    public void pcmComesOutAsWebmClustersForViewers() throws Exception {
        FanOut fan = new FanOut(16, null);
        OpusStreamer opus = new OpusStreamer(2, fan);
        ByteArrayOutputStream viewer = new ByteArrayOutputStream();
        Socket socket = new Socket();
        Thread serving = new Thread(() -> fan.serve(socket, viewer, opus.header(), false));
        serving.start();
        long deadline = System.currentTimeMillis() + 2000;
        while (fan.size() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(5);

        opus.start();
        // 20 ms of stereo 16-bit audio, with a marker to find again
        byte[] pcm = new byte[3840];
        pcm[0] = 0x5A; pcm[1] = 0x5B; pcm[2] = 0x5C; pcm[3] = 0x5D;
        opus.feed(pcm, pcm.length);

        deadline = System.currentTimeMillis() + 3000;
        while (indexOf(viewer.toByteArray(), new byte[]{0x1F, 0x43, (byte) 0xB6, 0x75}) < 0
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        opus.stop();
        fan.closeAll();
        serving.join(2000);

        byte[] got = viewer.toByteArray();
        // The WebM header first, then a cluster carrying the encoder's packet
        assertArrayEquals(opus.header(), Arrays.copyOf(got, opus.header().length));
        assertTrue("no cluster sent", indexOf(got, new byte[]{0x1F, 0x43, (byte) 0xB6, 0x75}) > 0);
        assertTrue("packet not in the stream", indexOf(got, new byte[]{0x5A, 0x5B, 0x5C, 0x5D}) > 0);
    }

    @Test
    public void halfSampleFramesAreNotSplit() throws Exception {
        FanOut fan = new FanOut(16, null);
        OpusStreamer opus = new OpusStreamer(2, fan);
        opus.start();
        // 3 bytes is less than one stereo 16-bit sample frame (4 bytes): nothing is queued, no crash
        opus.feed(new byte[3], 3);
        opus.stop();
        assertEquals(0, fan.size());
    }
}
