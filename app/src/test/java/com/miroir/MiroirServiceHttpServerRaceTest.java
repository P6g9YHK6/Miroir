package com.miroir;

import com.miroir.core.ErrorReporter;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * stopCapture() closing and nulling the server socket during accept() must not crash or
 * log an unexpected failure (the accept loop works on a local copy).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MiroirServiceHttpServerRaceTest {

    @Test
    public void stopCaptureDuringAcceptLoopDoesNotCrashTheServerThread() throws Exception {
        MiroirService.setHttpsEnabled(false);
        MiroirService service = new MiroirService();

        AtomicReference<Throwable> uncaught = new AtomicReference<>();
        Thread.UncaughtExceptionHandler original = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> uncaught.set(e));

        int errorsBefore = ErrorReporter.get().getRecentErrors().size();

        try {
            invoke(service, "startHttpServer", new Class<?>[]{int.class}, 0);

            long deadline = System.currentTimeMillis() + 2000;
            while (getField(service, "serverSocket") == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            Thread.sleep(100);

            // What a concurrent stopCapture() does
            invoke(service, "stopCapture", new Class<?>[]{});

            Thread.sleep(300);

            assertNull("the HttpServer thread must not crash when stopCapture() "
                + "concurrently closes the listening socket", uncaught.get());

            List<ErrorReporter.AppError> newErrors =
                ErrorReporter.get().getRecentErrors().subList(errorsBefore,
                    ErrorReporter.get().getRecentErrors().size());
            for (ErrorReporter.AppError err : newErrors) {
                boolean isTheRaceNpe = err.message != null
                    && err.message.contains("Unexpected HTTP server failure")
                    && err.detail != null && err.detail.contains("NullPointerException");
                assertTrue("a concurrent stop must not surface a NullPointerException "
                    + "from the accept loop, got: " + err.message + " / " + err.detail,
                    !isTheRaceNpe);
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original);
        }
    }

    private static void invoke(Object target, String name, Class<?>[] paramTypes, Object... args) throws Exception {
        Method m = MiroirService.class.getDeclaredMethod(name, paramTypes);
        m.setAccessible(true);
        m.invoke(target, args);
    }

    private static Object getField(Object target, String name) throws Exception {
        Field f = MiroirService.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }
}
