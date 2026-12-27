package com.miroir.opus;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class WebmMuxerTest {

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    @Test
    public void headerStartsWithEbmlAndCarriesOpusHead() {
        byte[] h = WebmMuxer.header(2, 48000);
        assertArrayEquals(new byte[]{0x1A, 0x45, (byte) 0xDF, (byte) 0xA3}, java.util.Arrays.copyOf(h, 4));
        assertTrue(indexOf(h, "webm".getBytes(StandardCharsets.US_ASCII)) > 0);
        assertTrue(indexOf(h, "A_OPUS".getBytes(StandardCharsets.US_ASCII)) > 0);
        int head = indexOf(h, "OpusHead".getBytes(StandardCharsets.US_ASCII));
        assertTrue(head > 0);
        assertEquals(2, h[head + 9]);
        // Segment with unknown size follows the EBML header
        assertTrue(indexOf(h, new byte[]{0x18, 0x53, (byte) 0x80, 0x67, 0x01, (byte) 0xFF}) > 0);
    }

    @Test
    public void clusterHoldsOneKeyframeBlock() {
        byte[] packet = {1, 2, 3, 4, 5};
        byte[] c = WebmMuxer.cluster(1234, packet, 0, packet.length);
        // 1F43B675, size, E7 (timestamp 1234 as two bytes), A3 (block)
        assertArrayEquals(new byte[]{0x1F, 0x43, (byte) 0xB6, 0x75}, java.util.Arrays.copyOf(c, 4));
        assertEquals(c.length - 5, c[4] & 0x7f);
        assertArrayEquals(new byte[]{(byte) 0xE7, (byte) 0x82, 0x04, (byte) 0xD2}, java.util.Arrays.copyOfRange(c, 5, 9));
        assertArrayEquals(new byte[]{(byte) 0xA3, (byte) 0x89, (byte) 0x81, 0, 0, (byte) 0x80, 1, 2, 3, 4, 5},
            java.util.Arrays.copyOfRange(c, 9, c.length));
    }

    @Test
    public void sizesUseTheShortestForm() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        WebmMuxer.writeSize(o, 126);
        WebmMuxer.writeSize(o, 127); // all ones in one byte means "unknown", so two bytes
        WebmMuxer.writeSize(o, 300);
        assertArrayEquals(new byte[]{(byte) 0xFE, 0x40, 0x7F, 0x41, 0x2C}, o.toByteArray());
    }
}
