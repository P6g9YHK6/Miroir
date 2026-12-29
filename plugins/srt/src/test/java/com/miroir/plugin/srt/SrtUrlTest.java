package com.miroir.plugin.srt;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class SrtUrlTest {
    @Test
    public void readsHostPortStreamIdAndLatency() {
        SrtUrl u = SrtUrl.parse("srt://example.com:8890?streamid=publish:live&latency=200", "", null);
        assertEquals("example.com", u.host);
        assertEquals(8890, u.port);
        assertEquals("publish:live", u.streamId);
        assertEquals(200, u.latencyMs);
        assertEquals("example.com:8890", u.where());
    }

    @Test
    public void aKeyTypedApartIsTheStreamId() {
        assertEquals("publish:cam", SrtUrl.parse("srt://10.0.0.2:9000?streamid=x", "publish:cam", null).streamId);
        assertEquals("::1", SrtUrl.parse("srt://[::1]:9000", "", null).host);
    }

    @Test
    public void refusesWhatItCantSend() {
        StringBuilder why = new StringBuilder();
        assertNull(SrtUrl.parse("rtmp://example.com/live", "", why));
        assertNull(SrtUrl.parse("srt://example.com", "", null));
        assertNull(SrtUrl.parse("srt://example.com:9000?passphrase=secret123", "", why));
        assertEquals("Not an srt:// addressPassphrases aren't supported yet", why.toString());
    }
}
