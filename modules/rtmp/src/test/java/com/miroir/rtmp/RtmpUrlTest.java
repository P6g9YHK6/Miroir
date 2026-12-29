package com.miroir.rtmp;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RtmpUrlTest {
    @Test
    public void youtubeWithAKey() {
        RtmpUrl u = RtmpUrl.parse(" rtmp://a.rtmp.youtube.com/live2/ ", "abcd-1234");
        assertFalse(u.tls);
        assertEquals("a.rtmp.youtube.com", u.host);
        assertEquals(1935, u.port);
        assertEquals("live2", u.app);
        assertEquals("abcd-1234", u.key);
        assertEquals("rtmp://a.rtmp.youtube.com:1935/live2", u.tcUrl());
        assertEquals("a.rtmp.youtube.com:1935", u.where());
    }

    @Test
    public void rtmpsOn443AndAPastedKey() {
        RtmpUrl u = RtmpUrl.parse("rtmps://live.example.com/app/inst/KeyX", "");
        assertTrue(u.tls);
        assertEquals(443, u.port);
        assertEquals("app/inst", u.app);
        assertEquals("KeyX", u.key);
        assertFalse(u.tcUrl().contains("KeyX"));
    }

    @Test
    public void portsAndIpv6() {
        RtmpUrl u = RtmpUrl.parse("rtmp://[fe80::1]:1936/live", "k");
        assertEquals("fe80::1", u.host);
        assertEquals(1936, u.port);
        assertEquals("rtmp://[fe80::1]:1936/live", u.tcUrl());
        assertEquals(8000, RtmpUrl.parse("RTMP://h:8000/live", "k").port);
    }

    @Test
    public void notAddresses() {
        assertNull(RtmpUrl.parse("http://x/live", "k"));
        assertNull(RtmpUrl.parse("rtmp://x", "k"));
        assertNull(RtmpUrl.parse("rtmp://x/live", ""));
        assertNull(RtmpUrl.parse("rtmp://x:99999/live", "k"));
        assertNull(RtmpUrl.parse("rtmp://user@x/live", "k"));
    }
}
