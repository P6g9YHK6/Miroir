package com.miroir.whip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;

public class SdpTest {
    /** As MediaMTX 1.23 answers an offer with picture only. */
    static final String MEDIAMTX = "v=0\r\no=- 7365609385291611708 1798530686 IN IP4 0.0.0.0\r\ns=-\r\nt=0 0\r\n"
        + "a=msid-semantic:WMS *\r\n"
        + "a=fingerprint:sha-256 b8:66:82:8C:8F:9B:D9:B9:E3:52:36:6E:E5:25:4A:08:4B:47:F1:7A:D5:57:9F:EC:8C:A7:72:56:19:92:DA:6E\r\n"
        + "a=group:BUNDLE 0 1\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\nc=IN IP4 0.0.0.0\r\na=setup:passive\r\na=mid:0\r\n"
        + "a=ice-ufrag:pOVXBvDNuYJcpMtb\r\na=ice-pwd:LhCAizFrMziXWjeUiJTBqoVPdhFJdDfu\r\na=rtcp-mux\r\na=rtcp-rsize\r\n"
        + "a=rtpmap:96 H264/90000\r\na=fmtp:96 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f\r\n"
        + "a=recvonly\r\n"
        + "a=candidate:2878742611 1 udp 2130648831 127.0.0.1 8189 typ host ufrag pOVXBvDNuYJcpMtb generation 0\r\n"
        + "a=candidate:2878742611 2 udp 2130648831 127.0.0.1 8189 typ host ufrag pOVXBvDNuYJcpMtb generation 0\r\n"
        + "a=candidate:18762293 1 udp 2130583295 192.168.1.101 8189 typ host ufrag pOVXBvDNuYJcpMtb generation 0\r\n"
        + "a=candidate:2205057698 1 udp 2130653951 fda3:4cb0::b350 8189 typ host generation 0\r\n"
        + "a=candidate:9 1 tcp 1 192.168.1.101 8189 typ host tcptype passive\r\n"
        + "a=candidate:10 1 udp 2130653951 3f2a.local 8189 typ host\r\n"
        + "a=end-of-candidates\r\n"
        + "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\nc=IN IP4 0.0.0.0\r\na=mid:1\r\na=rtpmap:111 opus/48000/2\r\na=recvonly\r\n";

    @Test public void readsMediaMtxsAnswer() {
        Sdp.Answer a = Sdp.parse(MEDIAMTX);
        assertEquals("pOVXBvDNuYJcpMtb", a.ufrag);
        assertEquals("LhCAizFrMziXWjeUiJTBqoVPdhFJdDfu", a.pwd);
        assertEquals("passive", a.setup);
        assertTrue(a.fingerprint.startsWith("B8:66:82"));
        assertEquals(96, a.videoPt);
        assertEquals(111, a.audioPt);
        // UDP, component 1, no mDNS names; best first
        assertEquals(3, a.candidates.size());
        assertEquals("fda3:4cb0::b350", a.candidates.get(0).host);
        assertEquals("127.0.0.1", a.candidates.get(1).host);
        assertEquals(8189, a.candidates.get(2).port);
        assertFalse(a.iceLite);
    }

    /** An ICE lite server may give its address in c= and m= only. */
    @Test public void readsALiteAnswerWithoutCandidates() {
        Sdp.Answer a = Sdp.parse("v=0\r\na=ice-lite\r\nm=audio 0 UDP/TLS/RTP/SAVPF 111\r\n"
            + "m=video 40000 UDP/TLS/RTP/SAVPF 102\r\nc=IN IP4 203.0.113.5\r\na=ice-ufrag:u\r\na=ice-pwd:p\r\n"
            + "a=fingerprint:sha-256 AA:BB\r\na=rtpmap:102 H264/90000\r\n");
        assertTrue(a.iceLite);
        assertEquals(-1, a.audioPt);
        assertEquals(102, a.videoPt);
        assertEquals(1, a.candidates.size());
        assertEquals("203.0.113.5", a.candidates.get(0).host);
        assertEquals(40000, a.candidates.get(0).port);
    }

    @Test public void offersBundledSendOnlyH264AndOpus() throws Exception {
        Sdp.Offer o = new Sdp.Offer();
        o.ufrag = "abcd";
        o.pwd = "abcdefghijklmnopqrstuvwx";
        o.fingerprint = "AA:BB";
        o.profileLevel = Sdp.profileLevel(new byte[]{0x67, 0x42, (byte) 0xc0, 0x1f});
        o.audio = true;
        o.videoSsrc = 4000000000L;
        o.audioSsrc = 5;
        o.candidates.add(new InetSocketAddress(InetAddress.getByName("192.168.1.20"), 40000));
        String s = Sdp.offer(o);
        assertTrue(s.startsWith("v=0\r\n"));
        assertTrue(s.contains("a=group:BUNDLE 0 1\r\n"));
        assertTrue(s.contains("m=video 9 UDP/TLS/RTP/SAVPF 96\r\n"));
        assertTrue(s.contains("m=audio 9 UDP/TLS/RTP/SAVPF 111\r\n"));
        assertTrue(s.contains("a=fmtp:96 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42c01f\r\n"));
        assertTrue(s.contains("a=rtpmap:111 opus/48000/2\r\n"));
        assertTrue(s.contains("a=ssrc:4000000000 cname:miroir\r\n"));
        assertTrue(s.contains("a=candidate:1 1 udp "));
        assertTrue(s.contains(" 192.168.1.20 40000 typ host\r\n"));
        // RFC 9725 4.4: each section bundled, muxed, send only, the phone as DTLS client
        assertEquals(2, count(s, "a=rtcp-mux-only\r\n"));
        assertEquals(2, count(s, "a=sendonly\r\n"));
        assertEquals(2, count(s, "a=setup:active\r\n"));
        assertEquals(2, count(s, "a=fingerprint:sha-256 AA:BB\r\n"));
        assertEquals(1, count(s, "a=end-of-candidates\r\n"));
    }

    @Test public void offersSoundAlone() {
        Sdp.Offer o = new Sdp.Offer();
        o.ufrag = "u";
        o.pwd = "p";
        o.fingerprint = "F";
        o.audio = true;
        o.audioChannels = 1;
        String s = Sdp.offer(o);
        assertTrue(s.contains("a=group:BUNDLE 1\r\n"));
        assertFalse(s.contains("m=video"));
        assertFalse(s.contains("stereo=1"));
        assertEquals(1, count(s, "a=end-of-candidates\r\n"));
    }

    private static int count(String s, String part) {
        int n = 0;
        for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + 1)) n++;
        return n;
    }
}
