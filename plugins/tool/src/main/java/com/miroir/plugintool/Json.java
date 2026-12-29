package com.miroir.plugintool;

import java.util.LinkedHashMap;
import java.util.Map;

/** Just enough JSON to read a plugin.json: an object of strings, numbers, booleans, arrays and objects. */
final class Json {
    private final String s;
    private int i;

    private Json(String s) { this.s = s; }

    static final class Obj {
        final Map<String, Object> map = new LinkedHashMap<>();

        boolean has(String k) { return map.get(k) instanceof String; }

        String str(String k) {
            Object v = map.get(k);
            if (!(v instanceof String)) throw new IllegalArgumentException("plugin.json: " + k + " must be a string");
            return (String) v;
        }

        long num(String k) {
            Object v = map.get(k);
            if (!(v instanceof Number)) throw new IllegalArgumentException("plugin.json: " + k + " must be a number");
            return ((Number) v).longValue();
        }
    }

    static Obj parse(String text) {
        Json j = new Json(text);
        Object v = j.value();
        j.space();
        if (!(v instanceof Obj) || j.i != text.length()) throw new IllegalArgumentException("Not one JSON object");
        return (Obj) v;
    }

    static String quote(String v) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : v.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    private void space() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

    private Object value() {
        space();
        if (i >= s.length()) throw new IllegalArgumentException("JSON ends early");
        char c = s.charAt(i);
        if (c == '{') {
            Obj o = new Obj();
            i++;
            space();
            if (s.charAt(i) == '}') { i++; return o; }
            while (true) {
                space();
                String k = string();
                space();
                expect(':');
                o.map.put(k, value());
                space();
                if (s.charAt(i) == ',') { i++; continue; }
                expect('}');
                return o;
            }
        }
        if (c == '[') {
            java.util.List<Object> l = new java.util.ArrayList<>();
            i++;
            space();
            if (s.charAt(i) == ']') { i++; return l; }
            while (true) {
                l.add(value());
                space();
                if (s.charAt(i) == ',') { i++; continue; }
                expect(']');
                return l;
            }
        }
        if (c == '"') return string();
        if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
        if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
        if (s.startsWith("null", i)) { i += 4; return null; }
        int start = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        if (start == i) throw new IllegalArgumentException("Bad JSON at " + i);
        String n = s.substring(start, i);
        return n.matches("-?\\d+") ? (Number) Long.parseLong(n) : (Number) Double.parseDouble(n);
    }

    private String string() {
        expect('"');
        StringBuilder b = new StringBuilder();
        while (true) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c != '\\') { b.append(c); continue; }
            char e = s.charAt(i++);
            switch (e) {
                case 'n': b.append('\n'); break;
                case 't': b.append('\t'); break;
                case 'r': b.append('\r'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'u': b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; break;
                default: b.append(e);
            }
        }
    }

    private void expect(char c) {
        if (i >= s.length() || s.charAt(i) != c) throw new IllegalArgumentException("Expected " + c + " at " + i);
        i++;
    }
}
