package com.miroir.plugin.srt;

import com.miroir.core.Hub;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SenderTest {
    private volatile boolean paused;

    private static Object field(Object o, String name) throws Exception {
        Field f = Sender.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    /** Frames held back while paused: after resuming, nothing is queued before a keyframe. */
    @Test
    public void afterAPauseOnlyAKeyframeIsQueued() throws Exception {
        Hub hub = (Hub) Proxy.newProxyInstance(Hub.class.getClassLoader(), new Class<?>[]{Hub.class}, (p, m, a) -> {
            if (m.getName().equals("paused")) return paused;
            Class<?> r = m.getReturnType();
            if (r == boolean.class) return false;
            if (r == int.class) return 0;
            if (r == long.class) return 0L;
            return null;
        });
        Sender s = new Sender("srt://127.0.0.1:9", "", SrtUrl.parse("srt://127.0.0.1:9", "", null), hub);
        Field live = Sender.class.getDeclaredField("live");
        live.setAccessible(true);
        live.setBoolean(s, true);
        ArrayDeque<?> queue = (ArrayDeque<?>) field(s, "queue");
        s.videoFormat(new byte[]{0x67, 0x42, 0, 0x1f}, new byte[]{0x68, (byte) 0xce, 0x3c, (byte) 0x80});
        byte[] key = {0, 0, 0, 1, 0x65, (byte) 0x88, 1}, inter = {0, 0, 0, 1, 0x41, (byte) 0x9a, 2};

        s.videoFrame(key, key.length, 0, true);
        s.videoFrame(inter, inter.length, 33_333, false);
        assertEquals(2, queue.size());
        paused = true;
        s.videoFrame(inter, inter.length, 66_666, false);
        paused = false;
        s.videoFrame(inter, inter.length, 100_000, false);
        assertEquals("no frame before a keyframe after the pause", 2, queue.size());
        s.videoFrame(key, key.length, 133_333, true);
        assertEquals(3, queue.size());
    }
}
