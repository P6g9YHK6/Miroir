package com.miroir.opus;

import com.miroir.core.FanOut;
import android.media.MediaFormat;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowMediaCodec;

import java.util.Arrays;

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
    public void packetsReachTheFormatsAndRtsp() throws Exception {
        FanOut rtsp = new FanOut(16, null);
        OpusStreamer opus = new OpusStreamer(2, rtsp);
        java.util.List<byte[]> got = new java.util.concurrent.CopyOnWriteArrayList<>();
        opus.setLive((track, packet, samples, ptsUs) -> got.add(packet));
        opus.start();
        // 20 ms of stereo 16-bit audio, with a marker to find again
        byte[] pcm = new byte[3840];
        pcm[0] = 0x5A; pcm[1] = 0x5B; pcm[2] = 0x5C; pcm[3] = 0x5D;
        opus.feed(pcm, pcm.length, 0);
        long deadline = System.currentTimeMillis() + 3000;
        while (got.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10);
        opus.stop();
        assertTrue("no packet for the formats", !got.isEmpty());
        assertTrue("packet not as encoded", indexOf(got.get(0), new byte[]{0x5A, 0x5B, 0x5C, 0x5D}) >= 0);
        assertEquals("opus", opus.track().codec);
    }

    @Test
    public void halfSampleFramesAreNotSplit() throws Exception {
        FanOut fan = new FanOut(16, null);
        OpusStreamer opus = new OpusStreamer(2, fan);
        opus.start();
        // 3 bytes is less than one stereo 16-bit sample frame (4 bytes): nothing is queued, no crash
        opus.feed(new byte[3], 3, 0);
        opus.stop();
        assertEquals(0, fan.size());
    }

    @Test
    public void packetSizesComeFromTheFirstByte() {
        assertEquals(960, OpusCodec.samples((byte) 0xfc));   // CELT 20 ms, one frame
        assertEquals(480, OpusCodec.samples((byte) 0xf0));  // CELT 10 ms
        assertEquals(960, OpusCodec.samples((byte) 0x08));   // SILK 20 ms
        assertEquals(1920, OpusCodec.samples((byte) 0xfd));  // two CELT 20 ms frames
    }

    @Test
    public void packetTimesFollowWhenTheSoundWasRecordedAcrossAGap() {
        OpusStreamer opus = new OpusStreamer(2, new FanOut(4, k -> {}));
        // 30 ms at 1 s, then nothing for 5 s, then 30 ms more: an encoder counting on would say 1.03 s
        opus.queued(new long[][]{{1_000_000, 1440}, {6_000_000, 1440}});
        assertEquals(1_000_000, opus.take(960));
        assertEquals(1_020_000, opus.take(960));
        assertEquals(6_010_000, opus.take(960));
    }
}
