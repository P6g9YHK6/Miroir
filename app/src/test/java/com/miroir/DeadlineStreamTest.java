package com.miroir;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** A viewer that vanished from the network is hung up on, instead of blocking a write for minutes. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DeadlineStreamTest {

    @Test
    public void aWriteStuckPastTheDeadlineIsHungUp() throws Exception {
        try (ServerSocket server = new ServerSocket(0);
             Socket viewer = new Socket("127.0.0.1", server.getLocalPort());
             Socket served = server.accept()) {
            viewer.setReceiveBufferSize(4096);
            served.setSendBufferSize(4096);
            // The viewer never reads: the writes fill the socket's buffers and then block
            com.miroir.core.DeadlineStream out = new com.miroir.core.DeadlineStream(served, 1024);
            AtomicReference<IOException> failed = new AtomicReference<>();
            Thread writer = new Thread(() -> {
                byte[] chunk = new byte[64 * 1024];
                try {
                    while (true) { out.write(chunk, 0, chunk.length); out.flush(); }
                } catch (IOException e) {
                    failed.set(e);
                }
            });
            writer.start();
            long start = android.os.SystemClock.uptimeMillis();
            // Wait for it to block
            Thread.sleep(500);
            assertTrue(writer.isAlive());

            assertEquals("not yet", 0, com.miroir.core.DeadlineStream.sweep(start + 1000));
            assertEquals(1, com.miroir.core.DeadlineStream.sweep(start + com.miroir.core.DeadlineStream.DEADLINE_MS + 1000));

            writer.join(5000);
            assertNotNull("the write ended with an error", failed.get());
            assertTrue(served.isClosed());
        }
    }

    @Test
    public void aStreamBetweenWritesIsLeftAlone() throws Exception {
        try (ServerSocket server = new ServerSocket(0);
             Socket viewer = new Socket("127.0.0.1", server.getLocalPort());
             Socket served = server.accept()) {
            com.miroir.core.DeadlineStream out = new com.miroir.core.DeadlineStream(served, 1024);
            out.write(new byte[100], 0, 100);
            out.flush();
            assertEquals(0, com.miroir.core.DeadlineStream.sweep(android.os.SystemClock.uptimeMillis() + 60_000));
            assertTrue(!served.isClosed());
            out.close();
        }
    }
}
