package com.miroir;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ViewersTest {

    @After public void tearDown() { Viewers.clear(); }

    private static Map<String, String> headers(String... pairs) {
        Map<String, String> h = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) h.put(pairs[i], pairs[i + 1]);
        return h;
    }

    @Test
    public void namesWhatIsWatching() {
        assertEquals("Chrome · Windows", Viewers.device(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"));
        assertEquals("Safari · iPhone", Viewers.device(
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1"));
        assertEquals("Firefox · Android", Viewers.device(
            "Mozilla/5.0 (Android 14; Mobile; rv:133.0) Gecko/133.0 Firefox/133.0"));
        assertEquals("Edge · Windows", Viewers.device(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0"));
        assertEquals("Safari · Mac", Viewers.device(
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15"));
        assertEquals("VLC", Viewers.device("VLC/3.0.21 LibVLC/3.0.21"));
        assertEquals("curl", Viewers.device("curl/8.5.0"));
        assertEquals("Home Assistant", Viewers.device("HomeAssistant/2024.12 aiohttp/3.11 Python/3.13"));
        assertEquals("python-requests", Viewers.device("python-requests/2.32.3"));
        assertEquals("Unknown", Viewers.device(null));
        assertEquals("Unknown", Viewers.device(""));
    }

    @Test
    public void readsTheAddressAProxyPassedOn() {
        assertEquals("192.0.2.60", Viewers.forwardedFor(headers("forwarded", "for=192.0.2.60;proto=http;by=203.0.113.43")));
        assertEquals("2001:db8:cafe::17", Viewers.forwardedFor(headers("forwarded", "For=\"[2001:db8:cafe::17]:4711\"")));
        assertEquals("192.168.1.20", Viewers.forwardedFor(headers("x-forwarded-for", "192.168.1.20, 10.0.0.1")));
        assertEquals("192.168.1.21", Viewers.forwardedFor(headers("x-real-ip", "192.168.1.21")));
        assertEquals("with a port", "192.168.1.22", Viewers.forwardedFor(headers("x-forwarded-for", "192.168.1.22:5000")));
        assertNull("hidden by the proxy", Viewers.forwardedFor(headers("forwarded", "for=unknown")));
        assertNull("only an address is taken", Viewers.forwardedFor(headers("x-forwarded-for", "<script>")));
        assertNull(Viewers.forwardedFor(headers()));
    }

    @Test
    public void keepsOneEntryPerStream() {
        int a = Viewers.add("192.168.1.20", headers("user-agent", "curl/8.5.0"), Viewers.MJPEG);
        Viewers.add("10.0.0.2", headers("x-forwarded-for", "192.168.1.30"), Viewers.WEBCODECS);
        assertEquals(2, Viewers.list().size());
        Viewers.Entry proxied = Viewers.list().get(1);
        assertEquals("192.168.1.30", proxied.address);
        assertEquals("10.0.0.2", proxied.via);
        assertNull("no proxy, no via", Viewers.list().get(0).via);

        Viewers.remove(a);
        assertEquals(1, Viewers.list().size());
        Viewers.clear();
        assertEquals(0, Viewers.list().size());
    }

    @Test
    public void controlNamesTheRealAddress() {
        assertEquals("192.168.1.5", Viewers.who("192.168.1.5", headers()));
        assertEquals("192.168.1.5", Viewers.who("192.168.1.5", headers("x-forwarded-for", "192.168.1.5")));
        assertEquals("192.168.1.5 (says 10.0.0.9)", Viewers.who("192.168.1.5", headers("x-forwarded-for", "10.0.0.9")));
    }
}
