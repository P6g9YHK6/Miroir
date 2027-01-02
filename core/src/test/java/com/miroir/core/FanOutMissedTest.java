package com.miroir.core;

import org.junit.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FanOutMissedTest {

    /** A viewer stuck on its first chunk loses the rest to an overflow: its sink is told how many. */
    @Test
    public void aSinkHearsWhatItsViewerLost() throws Exception {
        FanOut fan = new FanOut(2, null);
        CountDownLatch stuck = new CountDownLatch(1), go = new CountDownLatch(1);
        AtomicInteger written = new AtomicInteger(), missed = new AtomicInteger();
        CountDownLatch told = new CountDownLatch(1);
        try (ServerSocket server = new ServerSocket(0);
             Socket a = new Socket("127.0.0.1", server.getLocalPort());
             Socket b = server.accept()) {
            Thread serving = new Thread(() -> fan.serve(b, new FanOut.Sink() {
                @Override public void write(byte[] chunk) throws IOException {
                    if (written.getAndIncrement() == 0) {
                        stuck.countDown();
                        try { go.await(); } catch (InterruptedException e) { throw new IOException(e); }
                    }
                }
                @Override public void missed(int chunks) { missed.addAndGet(chunks); told.countDown(); }
            }, false));
            serving.start();
            while (fan.size() == 0) Thread.sleep(5);
            fan.publish(new byte[1], true);
            assertTrue(stuck.await(2, TimeUnit.SECONDS));
            // Two fit in the queue, the third overflows it: three lost, then two more before a keyframe
            for (int i = 0; i < 5; i++) fan.publish(new byte[1], false);
            fan.publish(new byte[1], true);
            go.countDown();
            assertTrue(told.await(2, TimeUnit.SECONDS));
            assertEquals(5, missed.get());
            fan.closeAll();
            serving.join(2000);
        }
    }

    /** A viewer stuck in a write when it's hung up still ends, though later frames overflow its queue. */
    @Test
    public void aStuckViewerStillSeesTheClose() throws Exception {
        FanOut fan = new FanOut(2, null);
        CountDownLatch stuck = new CountDownLatch(1), go = new CountDownLatch(1);
        AtomicInteger written = new AtomicInteger();
        try (ServerSocket server = new ServerSocket(0);
             Socket a = new Socket("127.0.0.1", server.getLocalPort());
             Socket b = server.accept()) {
            Thread serving = new Thread(() -> fan.serve(b, chunk -> {
                if (written.getAndIncrement() == 0) {
                    stuck.countDown();
                    try { go.await(); } catch (InterruptedException e) { throw new IOException(e); }
                }
            }, false));
            serving.start();
            while (fan.size() == 0) Thread.sleep(5);
            fan.publish(new byte[1], true);
            assertTrue(stuck.await(2, TimeUnit.SECONDS));
            fan.closeAll();
            // The new encoder's frames, past the queue's room, and a restart that clears it
            for (int i = 0; i < 5; i++) fan.publish(new byte[1], i == 0);
            fan.restartFromKeyframe();
            fan.publish(new byte[1], true);
            go.countDown();
            serving.join(3000);
            assertFalse(serving.isAlive());
            assertEquals(1, written.get());
        }
    }
}
