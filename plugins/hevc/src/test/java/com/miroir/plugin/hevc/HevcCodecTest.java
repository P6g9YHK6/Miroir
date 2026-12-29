package com.miroir.plugin.hevc;

import com.miroir.core.VideoCodec;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class HevcCodecTest {
    @Test
    public void takesTwoThirdsOfH264sBitrate() {
        // H.264 gives 1280x720 at 30 fps and 60 % about 1.9 Mbit/s
        int h264 = (int) Math.round(1280 * 720 * 30 * (0.02 + 50 / 90.0 * 0.08));
        assertEquals(h264 * 2 / 3.0, HevcCodec.bitrate(1280, 720, 30, 60), 2);
        assertEquals(400_000, HevcCodec.bitrate(160, 120, 1, 10));
    }

    @Test
    public void hasTheEncodersOwnProfileOnly() {
        HevcCodec c = new HevcCodec();
        assertEquals("h265", c.id());
        assertEquals(VideoCodec.AUTO, c.parseProfile(" Auto "));
        assertNull(c.parseProfile("high"));
        assertTrue(c.offers(VideoCodec.AUTO));
        assertFalse(c.offers("main"));
    }

    @Test
    public void framesFromBeforeARestGetTheWakingTime() {
        assertTrue(com.miroir.core.SurfaceEncoder.fromBeforeRest(5_000_000, 4_000_000, 9_000_000, 100));
        assertFalse(com.miroir.core.SurfaceEncoder.fromBeforeRest(9_500_000, 4_000_000, 9_000_000, 100));
        assertFalse(com.miroir.core.SurfaceEncoder.fromBeforeRest(5_000_000, 4_000_000, 9_000_000, 2000));
    }

    /** Robolectric's phone lists no encoder: no H.265 */
    @Test
    public void aPhoneWithoutTheEncoderHasNoH265() {
        assertFalse(HevcCodec.hasEncoder());
    }
}
