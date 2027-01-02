package com.miroir.rtmp;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class Amf0Test {
    @Test
    public void writesTheBytesOfTheSpec() {
        assertArrayEquals(new byte[]{2, 0, 7, 'c', 'o', 'n', 'n', 'e', 'c', 't', 0, 0x3f, (byte) 0xf0, 0, 0, 0, 0, 0, 0, 5},
            Amf0.write("connect", 1.0, null));
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("a", true);
        assertArrayEquals(new byte[]{3, 0, 1, 'a', 1, 1, 0, 0, 9}, Amf0.write(o));
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        Amf0.ecmaArray(b, o);
        assertArrayEquals(new byte[]{8, 0, 0, 0, 1, 0, 1, 'a', 1, 1, 0, 0, 9}, b.toByteArray());
    }

    @Test
    public void readsBackWhatItWrites() throws Exception {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("code", "NetStream.Publish.Start");
        inner.put("n", 2.5);
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("info", inner);
        o.put("ok", false);
        byte[] w = Amf0.write("onStatus", 0.0, null, o, "é");
        List<Object> r = Amf0.read(w, 0, w.length);
        assertEquals(Arrays.asList("onStatus", 0.0, null, o, "é"), r);
    }

    @Test
    public void readsArraysAndUndefined() throws Exception {
        byte[] b = {10, 0, 0, 0, 2, 0, 0x40, 0, 0, 0, 0, 0, 0, 0, 6, 1, 0};
        assertEquals(Arrays.asList(Arrays.asList(2.0, null), false), Amf0.read(b, 0, b.length));
    }

    private static byte[] nested(int depth) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int i = 0; i < depth; i++) b.write(new byte[]{10, 0, 0, 0, 1}, 0, 5);
        b.write(5);
        return b.toByteArray();
    }

    @Test
    public void deepNestingIsAnIoError() throws Exception {
        byte[] ok = nested(5);
        assertEquals(1, Amf0.read(ok, 0, ok.length).size());
        byte[] deep = nested(100_000);
        try {
            Amf0.read(deep, 0, deep.length);
            throw new AssertionError("read");
        } catch (java.io.IOException expected) {
        }
    }
}
