package com.miroir;

import com.miroir.core.FanOut;
import org.junit.Test;

import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;

import static org.junit.Assert.assertEquals;

public class FanOutDeliveryTest {

    @Test
    public void nothingPublishedSaysSo() {
        assertEquals(-1f, new FanOut(4, null).worstDelivered(), 0);
    }

    @Test
    public void aViewerThatReadsEverythingGotEverything() throws Exception {
        FanOut fan = new FanOut(16, null);
        try (ServerSocket server = new ServerSocket(0);
             Socket reader = new Socket("127.0.0.1", server.getLocalPort());
             Socket writer = server.accept()) {
            Thread serving = new Thread(() -> fan.serve(writer, writeTo(writer), new byte[0], false));
            serving.start();
            Thread draining = new Thread(() -> drain(reader));
            draining.start();
            while (fan.size() == 0) Thread.sleep(5);
            fan.worstDelivered(); // a new viewer counts from the next look
            for (int i = 0; i < 10; i++) fan.publish(new byte[100], true);
            Thread.sleep(200);
            assertEquals(1f, fan.worstDelivered(), 0);
            fan.closeAll();
            serving.join(2000);
        }
    }

    private static java.io.OutputStream writeTo(Socket s) {
        try { return s.getOutputStream(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void drain(Socket s) {
        try (InputStream in = s.getInputStream()) {
            byte[] b = new byte[4096];
            while (in.read(b) >= 0) { /* keep reading */ }
        } catch (Exception ignored) {}
    }
}
