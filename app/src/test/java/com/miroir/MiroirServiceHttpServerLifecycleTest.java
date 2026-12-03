package com.miroir;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.ServerSocket;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** stopCapture() closes the listener, so the next start picks up a changed HTTP/HTTPS setting. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MiroirServiceHttpServerLifecycleTest {

    @Test
    public void stopCaptureClosesAndClearsTheListeningSocket() throws Exception {
        MiroirService service = new MiroirService();

        ServerSocket socket = new ServerSocket(0);
        Thread thread = new Thread(() -> { });

        setField(service, "serverSocket", socket);
        setField(service, "serverThread", thread);

        invokeStopCapture(service);

        assertTrue("the previously open listener must be closed so a stale socket "
            + "can't be reused under a different protocol", socket.isClosed());
        assertNull("serverSocket must be cleared so the next start rebuilds it",
            getField(service, "serverSocket"));
        assertNull("serverThread must be cleared", getField(service, "serverThread"));
    }

    @Test
    public void stopCaptureWithNoServerRunningDoesNotThrow() throws Exception {
        MiroirService service = new MiroirService();
        invokeStopCapture(service);
        assertNull(getField(service, "serverSocket"));
    }

    private static void invokeStopCapture(MiroirService service) throws Exception {
        Method m = MiroirService.class.getDeclaredMethod("stopCapture");
        m.setAccessible(true);
        m.invoke(service);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = MiroirService.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Object getField(Object target, String name) throws Exception {
        Field f = MiroirService.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }
}
