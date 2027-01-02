package com.miroir.rtmp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** AMF0, the values RTMP's commands and metadata are written in: numbers, booleans, strings, objects. */
final class Amf0 {
    static final int NUMBER = 0, BOOLEAN = 1, STRING = 2, OBJECT = 3, NULL = 5, UNDEFINED = 6, ECMA_ARRAY = 8,
        OBJECT_END = 9, STRICT_ARRAY = 10, DATE = 11, LONG_STRING = 12;

    /** Deeper than any command or metadata: past it, a server's nesting would overflow the stack */
    private static final int MAX_DEPTH = 32;

    private Amf0() {}

    /** Values one after the other: Number, Boolean, String, Map (an object) and null. */
    static byte[] write(Object... values) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (Object v : values) value(o, v);
        return o.toByteArray();
    }

    /** {@code m} as an ECMA array, as onMetaData has it. */
    static void ecmaArray(ByteArrayOutputStream o, Map<String, ?> m) {
        o.write(ECMA_ARRAY);
        u32(o, m.size());
        properties(o, m);
    }

    @SuppressWarnings("unchecked")
    static void value(ByteArrayOutputStream o, Object v) {
        if (v == null) {
            o.write(NULL);
        } else if (v instanceof Number) {
            o.write(NUMBER);
            long bits = Double.doubleToLongBits(((Number) v).doubleValue());
            for (int i = 7; i >= 0; i--) o.write((int) (bits >>> (8 * i)));
        } else if (v instanceof Boolean) {
            o.write(BOOLEAN);
            o.write((Boolean) v ? 1 : 0);
        } else if (v instanceof String) {
            byte[] b = ((String) v).getBytes(StandardCharsets.UTF_8);
            if (b.length > 0xffff) {
                o.write(LONG_STRING);
                u32(o, b.length);
            } else {
                o.write(STRING);
                u16(o, b.length);
            }
            o.write(b, 0, b.length);
        } else if (v instanceof Map) {
            o.write(OBJECT);
            properties(o, (Map<String, ?>) v);
        } else if (v instanceof List) {
            List<?> l = (List<?>) v;
            o.write(0x0a);  // strict array
            u32(o, l.size());
            for (Object e : l) value(o, e);
        } else {
            throw new IllegalArgumentException("Not an AMF0 value: " + v.getClass());
        }
    }

    private static void properties(ByteArrayOutputStream o, Map<String, ?> m) {
        for (Map.Entry<String, ?> e : m.entrySet()) {
            byte[] k = e.getKey().getBytes(StandardCharsets.UTF_8);
            u16(o, k.length);
            o.write(k, 0, k.length);
            value(o, e.getValue());
        }
        u16(o, 0);
        o.write(OBJECT_END);
    }

    private static void u16(ByteArrayOutputStream o, int v) {
        o.write(v >>> 8);
        o.write(v);
    }

    private static void u32(ByteArrayOutputStream o, long v) {
        o.write((int) (v >>> 24));
        o.write((int) (v >>> 16));
        o.write((int) (v >>> 8));
        o.write((int) v);
    }

    /** Every value in {@code b}: Double, Boolean, String, Map, List, or null. */
    static List<Object> read(byte[] b, int from, int to) throws IOException {
        Reader r = new Reader(b, from, to);
        List<Object> out = new ArrayList<>();
        while (r.pos < to) out.add(r.value());
        return out;
    }

    private static final class Reader {
        final byte[] b;
        final int end;
        int pos, depth;

        Reader(byte[] b, int from, int to) {
            this.b = b;
            this.pos = from;
            this.end = to;
        }

        private int u8() throws IOException {
            if (pos >= end) throw new IOException("AMF0 cut short");
            return b[pos++] & 0xff;
        }

        private int u16() throws IOException { return (u8() << 8) | u8(); }

        private long u32() throws IOException { return ((long) u16() << 16) | u16(); }

        private String utf8(long n) throws IOException {
            if (n > end - pos) throw new IOException("AMF0 cut short");
            String s = new String(b, pos, (int) n, StandardCharsets.UTF_8);
            pos += (int) n;
            return s;
        }

        Object value() throws IOException {
            int type = u8();
            if (type != OBJECT && type != ECMA_ARRAY && type != STRICT_ARRAY) return scalar(type);
            if (++depth > MAX_DEPTH) throw new IOException("AMF0 nested too deep");
            try {
                return nested(type);
            } finally {
                depth--;
            }
        }

        private Object nested(int type) throws IOException {
            switch (type) {
                case OBJECT: return properties();
                case ECMA_ARRAY: u32(); return properties();
                default: {
                    long n = u32();
                    List<Object> l = new ArrayList<>();
                    for (long i = 0; i < n; i++) l.add(value());
                    return l;
                }
            }
        }

        private Object scalar(int type) throws IOException {
            switch (type) {
                case NUMBER: return Double.longBitsToDouble((u32() << 32) | u32());
                case BOOLEAN: return u8() != 0;
                case STRING: return utf8(u16());
                case LONG_STRING: return utf8(u32());
                case DATE: pos += 10; if (pos > end) throw new IOException("AMF0 cut short"); return null;
                case NULL: case UNDEFINED: return null;
                default: throw new IOException("AMF0 type " + type + " not read");
            }
        }

        private Map<String, Object> properties() throws IOException {
            Map<String, Object> m = new LinkedHashMap<>();
            while (true) {
                String k = utf8(u16());
                if (k.isEmpty() && pos < end && (b[pos] & 0xff) == OBJECT_END) { pos++; return m; }
                m.put(k, value());
            }
        }
    }
}
