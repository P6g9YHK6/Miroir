package com.miroir.h264;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.media.MediaCodecInfo.CodecProfileLevel;

import org.junit.Test;

public class H264ProfilesTest {

    // A typical phone: Constrained Baseline and High, no Main
    private static final int[][] PHONE = {
        {0x10000, CodecProfileLevel.AVCLevel31},
        {CodecProfileLevel.AVCProfileBaseline, CodecProfileLevel.AVCLevel41},
        {0x80000, CodecProfileLevel.AVCLevel42},
        {CodecProfileLevel.AVCProfileHigh, CodecProfileLevel.AVCLevel4},
    };

    @Test public void offersWhatTheEncoderLists() {
        assertTrue(H264Profiles.offers(PHONE, H264Profiles.AUTO));
        assertTrue(H264Profiles.offers(PHONE, H264Profiles.BASELINE));
        assertFalse(H264Profiles.offers(PHONE, H264Profiles.MAIN));
        assertTrue(H264Profiles.offers(PHONE, H264Profiles.HIGH));
        // Nothing listed: nothing is blocked, and the encoder's refusal falls back to Auto
        assertTrue(H264Profiles.offers(new int[0][], H264Profiles.AUTO));
        assertTrue(H264Profiles.offers(new int[0][], H264Profiles.BASELINE));
    }

    @Test public void asksForTheHighestLevelOfThatProfile() {
        assertEquals(CodecProfileLevel.AVCLevel41, H264Profiles.level(PHONE, H264Profiles.BASELINE));
        assertEquals(CodecProfileLevel.AVCLevel42, H264Profiles.level(PHONE, H264Profiles.HIGH));
        assertEquals(0, H264Profiles.level(PHONE, H264Profiles.MAIN));
        assertEquals(0, H264Profiles.askLevel(PHONE, H264Profiles.AUTO));
        assertEquals(CodecProfileLevel.AVCLevel41, H264Profiles.askLevel(new int[0][], H264Profiles.MAIN));
    }

    @Test public void readsTheProfileFromTheSps() {
        assertEquals(H264Profiles.BASELINE, H264Profiles.ofSps(new byte[]{0x67, 66, (byte) 0xc0, 31}));
        assertEquals(H264Profiles.MAIN, H264Profiles.ofSps(new byte[]{0x67, 77, 0, 31}));
        assertEquals(H264Profiles.HIGH, H264Profiles.ofSps(new byte[]{0x67, 100, 0, 40}));
        assertNull(H264Profiles.ofSps(new byte[]{0x67, (byte) 244, 0, 40}));
        assertNull(H264Profiles.ofSps(null));
    }

    @Test public void takesTheAdbValues() {
        assertEquals(H264Profiles.BASELINE, H264Profiles.parse(" Baseline "));
        assertEquals(H264Profiles.AUTO, H264Profiles.parse("auto"));
        assertNull(H264Profiles.parse("extended"));
        assertNull(H264Profiles.parse(null));
        assertEquals(0, H264Profiles.codecProfile(H264Profiles.AUTO));
        assertEquals(CodecProfileLevel.AVCProfileMain, H264Profiles.codecProfile(H264Profiles.MAIN));
    }
}
