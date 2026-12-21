package com.miroir;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class HttpsRedirectTest {

    @Test
    public void keepsTheHostAndThePath() {
        assertEquals("https://miroir.local:8080/?pin=123456", MiroirService.httpsLocation("miroir.local:8080", "10.0.0.2", 8080, "/?pin=123456"));
        assertEquals("https://[fe80::1]:8080/stream", MiroirService.httpsLocation("[fe80::1]:8080", "10.0.0.2", 8080, "/stream"));
    }

    @Test
    public void aStrangeHostIsReplacedByThePhonesAddress() {
        assertEquals("https://10.0.0.2:8080/", MiroirService.httpsLocation(null, "10.0.0.2", 8080, "/"));
        assertEquals("https://10.0.0.2:8080/", MiroirService.httpsLocation("evil.com/x?", "10.0.0.2", 8080, "/"));
        assertEquals("https://[fe80::2]:8443/", MiroirService.httpsLocation("", "fe80::2", 8443, "/"));
    }
}
