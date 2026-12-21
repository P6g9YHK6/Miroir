package com.miroir;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class PortSnifferTest {

    private static PortSniffer.Kind kind(String start) {
        byte[] b = start.getBytes(StandardCharsets.ISO_8859_1);
        return PortSniffer.classify(b, b.length);
    }

    @Test
    public void tlsByItsFirstByte() {
        assertEquals(PortSniffer.Kind.TLS, PortSniffer.classify(new byte[]{0x16, 3, 1}, 3));
    }

    @Test
    public void rtspByItsRequestLine() {
        assertEquals(PortSniffer.Kind.RTSP, kind("OPTIONS rtsp://miroir.local:8080/live RTSP/1.0\r\nCSeq: 1\r\n"));
        assertEquals(PortSniffer.Kind.RTSP, kind("DESCRIBE rtsp://10.0.0.2:8080/live RTSP/1.0\r\n"));
        assertEquals(PortSniffer.Kind.RTSP, kind("SETUP rtsp://h/live/trackID=0 RTSP/1.0\n"));
    }

    @Test
    public void httpRightAwayUnlessItCouldStillBeRtsp() {
        assertEquals(PortSniffer.Kind.HTTP, kind("GET /stream HTTP/1.1\r\n"));
        assertEquals("GET is never RTSP, no need to wait", PortSniffer.Kind.HTTP, kind("GET /"));
        assertEquals(PortSniffer.Kind.HTTP, kind("POST /onvif/device_service HTTP/1.1\r\n"));
        assertEquals("a browser's preflight", PortSniffer.Kind.HTTP, kind("OPTIONS /ping HTTP/1.1\r\n"));
        assertEquals(PortSniffer.Kind.HTTP, kind("garbage"));
        assertNull("OPTIONS is in both: wait for the line", kind("OPTIONS rtsp://h/li"));
        assertNull(kind("DESC"));
        assertNull(PortSniffer.classify(new byte[0], 0));
    }
}
