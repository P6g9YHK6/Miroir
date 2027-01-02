package com.miroir.control;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WebSocketConnectionTest {

    private final ByteArrayOutputStream in = new ByteArrayOutputStream(), out = new ByteArrayOutputStream();

    /** A client frame; {@code first} is the FIN bit and opcode. */
    private void frame(int first, byte[] data) {
        in.write(first);
        if (data.length < 126) {
            in.write(0x80 | data.length);
        } else if (data.length <= 0xffff) {
            in.write(0x80 | 126);
            in.write(data.length >> 8);
            in.write(data.length);
        } else {
            in.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) in.write((int) ((long) data.length >> 8 * i));
        }
        byte[] mask = {1, 2, 3, 4};
        in.write(mask, 0, 4);
        for (int i = 0; i < data.length; i++) in.write(data[i] ^ mask[i & 3]);
    }

    private void frame(int first, String text) { frame(first, text.getBytes(StandardCharsets.UTF_8)); }

    private WebSocketConnection open() { return new WebSocketConnection(new ByteArrayInputStream(in.toByteArray()), out); }

    @Test
    public void acceptKeyMatchesTheRfcExample() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", WebSocketConnection.acceptKey("dGhlIHNhbXBsZSBub25jZQ=="));
    }

    @Test
    public void readsShortLongAndSplitMessagesWithAPingBetween() throws Exception {
        char[] big = new char[60_000];
        Arrays.fill(big, 'x');
        frame(0x81, "h\u00e9llo");
        frame(0x81, new String(big));
        frame(0x01, "one ");
        frame(0x89, "hi");
        frame(0x80, "two");
        frame(0x88, "");
        WebSocketConnection ws = open();
        assertEquals("h\u00e9llo", ws.read());
        assertEquals(60_000, ws.read().length());
        assertEquals("one two", ws.read());
        assertNull(ws.read());
        assertArrayEquals(new byte[]{(byte) 0x8a, 2, 'h', 'i', (byte) 0x88, 0}, out.toByteArray());
    }

    @Test
    public void sendsEachLengthForm() throws Exception {
        WebSocketConnection ws = open();
        int[] sizes = {125, 126, 0xffff, 0x10000, 262_144 * 3};
        for (int n : sizes) {
            out.reset();
            char[] c = new char[n];
            Arrays.fill(c, 'a');
            ws.send(new String(c));
            byte[] f = out.toByteArray();
            assertEquals(0x81, f[0] & 0xff);
            int head = n < 126 ? 2 : n <= 0xffff ? 4 : 10;
            long len = n < 126 ? f[1] : 0;
            for (int i = 2; i < head; i++) len = len << 8 | (f[i] & 0xff);
            if (n >= 126) assertEquals(n <= 0xffff ? 126 : 127, f[1] & 0xff);
            assertEquals(n, len);
            assertEquals(head + n, f.length);
        }
    }

    @Test
    public void refusesOversizedMessagesWholeOrInPieces() {
        frame(0x81, new byte[WebSocketConnection.MAX_MESSAGE + 1]);
        assertThrows(IOException.class, () -> open().read());
        in.reset();
        frame(0x01, new byte[40_000]);
        frame(0x80, new byte[40_000]);
        assertThrows(IOException.class, () -> open().read());
    }

    @Test
    public void refusesBrokenFrames() {
        byte[][] bad = {
            {(byte) 0x81, 1, 'a'},                          // not masked
            {(byte) 0x82, (byte) 0x80, 0, 0, 0, 0},         // binary
            {(byte) 0x80, (byte) 0x80, 0, 0, 0, 0},         // continues nothing
            {(byte) 0xc1, (byte) 0x80, 0, 0, 0, 0},         // extension bit
            {(byte) 0x09, (byte) 0x80, 0, 0, 0, 0},         // split ping
            {(byte) 0x81, (byte) 0xff, -1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, // negative length
        };
        for (byte[] b : bad) {
            in.reset();
            in.write(b, 0, b.length);
            assertThrows(Arrays.toString(b), IOException.class, () -> open().read());
        }
    }

    @Test
    public void pingsOnceWhenQuietThenGivesUp() {
        InputStream quiet = new InputStream() {
            @Override public int read() throws IOException { throw new SocketTimeoutException(); }
        };
        assertThrows(SocketTimeoutException.class, () -> new WebSocketConnection(quiet, out).read());
        assertArrayEquals(new byte[]{(byte) 0x89, 0}, out.toByteArray());
    }
}
