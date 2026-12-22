package com.miroir;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/** On Android 9 peeking closed every connection: the sniffed one must stay open and whole. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PortSnifferSocketTest {

    @Test
    public void theConnectionStaysOpenAndKeepsItsFirstBytes() throws Exception {
        byte[] request = "GET /ping HTTP/1.1\r\nHost: x\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket accepted = server.accept()) {
            OutputStream out = client.getOutputStream();
            out.write(request);
            out.flush();

            PortSniffer.Result r = PortSniffer.sniff(accepted, 2000);

            assertEquals(PortSniffer.Kind.HTTP, r.kind);
            assertFalse(r.socket.isClosed());
            byte[] got = new byte[request.length];
            InputStream in = r.socket.getInputStream();
            for (int n = 0; n < got.length; ) n += in.read(got, n, got.length - n);
            assertArrayEquals(request, got);
            // And the answer still reaches the other side
            r.socket.getOutputStream().write('k');
            r.socket.getOutputStream().flush();
            assertEquals('k', client.getInputStream().read());
        }
    }
}
