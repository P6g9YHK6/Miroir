package com.miroir.onvif;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WsDiscoveryTest {

    private static String probe(String types) {
        return "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\""
            + " xmlns:a=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\" xmlns:d=\"http://schemas.xmlsoap.org/ws/2005/04/discovery\""
            + " xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\"><s:Header>"
            + "<a:MessageID>uuid:1234-abcd</a:MessageID><a:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</a:To>"
            + "<a:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</a:Action></s:Header>"
            + "<s:Body><d:Probe>" + (types != null ? "<d:Types>" + types + "</d:Types>" : "") + "</d:Probe></s:Body></s:Envelope>";
    }

    @Test
    public void answersProbesForCamerasOrAnything() {
        assertTrue(WsDiscovery.wantsUs(probe("dn:NetworkVideoTransmitter")));
        assertTrue(WsDiscovery.wantsUs(probe("tds:Device")));
        assertTrue(WsDiscovery.wantsUs(probe(null)));
        assertTrue(WsDiscovery.wantsUs(probe("")));
        assertFalse("a printer search", WsDiscovery.wantsUs(probe("wsdp:Device_printer pub:Computer")));
        String matches = WsDiscovery.probeMatches("uuid:1", "urn:uuid:x", "http://a/onvif/device_service", "s");
        assertFalse("our own answer", WsDiscovery.wantsUs(matches));
    }

    @Test
    public void matchRelatesToTheProbe() {
        assertEquals("uuid:1234-abcd", WsDiscovery.messageId(probe(null)));
        String m = WsDiscovery.probeMatches("uuid:1234-abcd", "urn:uuid:dev", "http://192.168.1.30:8080/onvif/device_service",
            WsDiscovery.scopes("Pixel 7"));
        assertTrue(m.contains("<a:RelatesTo>uuid:1234-abcd</a:RelatesTo>"));
        assertTrue(m.contains("<d:XAddrs>http://192.168.1.30:8080/onvif/device_service</d:XAddrs>"));
        assertTrue(m.contains("<a:Address>urn:uuid:dev</a:Address>"));
        assertTrue(m.contains("dn:NetworkVideoTransmitter"));
        assertTrue(m.contains("onvif://www.onvif.org/hardware/Pixel_7"));
        assertTrue(WsDiscovery.bye("urn:uuid:dev").contains("<d:Bye>"));
    }

    @Test
    public void aFailedAnswerIsNoEnd() throws Exception {
        java.net.DatagramSocket closed = new java.net.DatagramSocket();
        closed.close();
        assertFalse(WsDiscovery.reply(closed, new byte[]{1}, java.net.InetAddress.getLoopbackAddress(), 3702));
    }
}
