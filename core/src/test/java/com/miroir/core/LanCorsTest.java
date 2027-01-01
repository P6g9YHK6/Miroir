package com.miroir.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** A printer's dashboard on the network may read the picture; a website never. */
public class LanCorsTest {
    private static String allowed(String origin) {
        return "Access-Control-Allow-Origin: " + origin + "\r\nVary: Origin\r\n";
    }

    @Test
    public void localOriginsMayRead() {
        for (String o : new String[]{"http://192.168.1.20", "http://127.0.0.1:8080", "http://voron.local",
                "http://mainsail", "https://printer.lan:7125", "http://[fd00::5]"}) {
            assertEquals(o, allowed(o), Lan.corsFor(o));
        }
    }

    @Test
    public void websitesMayNot() {
        for (String o : new String[]{null, "", "null", "https://example.com", "http://phone.attacker.net",
                "http://192.168.1.20.nip.io", "file://", "chrome-extension://abc"}) {
            assertEquals(String.valueOf(o), "", Lan.corsFor(o));
        }
    }
}
