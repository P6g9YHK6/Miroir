package com.miroir;

import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Who is watching: one entry per open video stream, for the app and the page's Diagnostics. */
final class Viewers {
    // Compiled once: asked on every connection
    private static final Pattern FORWARDED_FOR = Pattern.compile("(?i)for=\"?([^;,\"]+)");
    private static final Pattern IP_CHARS = Pattern.compile("[0-9A-Fa-f.:]+");


    static final String MJPEG = "MJPEG", H264 = "H.264", WEBCODECS = "H.264 WebCodecs", RTSP = "RTSP";

    static final class Entry {
        final int id;
        /** The viewer's address, the one a proxy passed on when there is one. */
        final String address;
        /** The proxy's own address when it came through one, else null. */
        final String via;
        final String device, format;
        final long since;

        Entry(int id, String address, String via, String device, String format, long since) {
            this.id = id; this.address = address; this.via = via; this.device = device; this.format = format; this.since = since;
        }

        long seconds() { return Math.max(0, (SystemClock.elapsedRealtime() - since) / 1000); }
    }

    private static final List<Entry> entries = new CopyOnWriteArrayList<>();
    private static final AtomicInteger nextId = new AtomicInteger();

    private Viewers() {}

    /** {@code direct} is the address the connection comes from. Returns the id to {@link #remove} it with. */
    static int add(String direct, Map<String, String> headers, String format) {
        String client = forwardedFor(headers);
        boolean proxied = client != null && !client.equals(direct);
        Entry e = new Entry(nextId.incrementAndGet(), proxied ? client : direct, proxied ? direct : null,
            device(headers.get("user-agent")), format, SystemClock.elapsedRealtime());
        entries.add(e);
        return e.id;
    }

    static void remove(int id) {
        for (Entry e : entries) if (e.id == id) entries.remove(e);
    }

    static List<Entry> list() { return new ArrayList<>(entries); }

    static void clear() { entries.clear(); }

    /**
     * The viewer's own address as a proxy passed it on, from Forwarded, X-Forwarded-For or
     * X-Real-IP, or null. Anyone can send these, so they're only shown, never trusted.
     */
    static String forwardedFor(Map<String, String> headers) {
        String forwarded = headers.get("forwarded");
        if (forwarded != null) {
            // The first hop: for=192.0.2.60;proto=http, for="[2001:db8::1]:4711"
            Matcher m = FORWARDED_FOR.matcher(forwarded);
            if (m.find()) {
                String ip = address(m.group(1));
                if (ip != null) return ip;
            }
        }
        String list = headers.get("x-forwarded-for");
        if (list != null) {
            String ip = address(list.split(",")[0]);
            if (ip != null) return ip;
        }
        String real = headers.get("x-real-ip");
        return real != null ? address(real) : null;
    }

    /** The connection's own address, with a different one a proxy header claims marked as such. */
    static String who(String direct, Map<String, String> headers) {
        String claimed = forwardedFor(headers);
        return claimed == null || claimed.equals(direct) ? direct : direct + " (says " + claimed + ")";
    }

    /** An IP address without brackets or port, or null for anything else, such as "unknown". */
    private static String address(String raw) {
        String s = raw.trim();
        if (s.startsWith("[")) {
            int end = s.indexOf(']');
            if (end < 0) return null;
            s = s.substring(1, end);
        } else if (s.indexOf(':') == s.lastIndexOf(':') && s.contains(".")) {
            // IPv4 with a port
            int colon = s.indexOf(':');
            if (colon > 0) s = s.substring(0, colon);
        }
        if (s.isEmpty() || s.length() > 45 || !IP_CHARS.matcher(s).matches() || !(s.contains(".") || s.contains(":"))) return null;
        return s;
    }

    private static final String[][] BROWSERS = {
        {"Edg/", "Edge"}, {"OPR/", "Opera"}, {"SamsungBrowser/", "Samsung Internet"}, {"Firefox/", "Firefox"},
        {"FxiOS/", "Firefox"}, {"CriOS/", "Chrome"}, {"Chrome/", "Chrome"}, {"Safari/", "Safari"},
    };
    private static final String[][] SYSTEMS = {
        {"iPhone", "iPhone"}, {"iPad", "iPad"}, {"Android", "Android"}, {"CrOS", "ChromeOS"},
        {"Windows", "Windows"}, {"Mac OS X", "Mac"}, {"Macintosh", "Mac"}, {"Linux", "Linux"},
    };

    /** A short name for what is watching, such as "Chrome · Windows" or "VLC", the same in every language. */
    static String device(String userAgent) {
        if (userAgent == null || userAgent.trim().isEmpty()) return "Unknown";
        String ua = userAgent.trim();
        String lower = ua.toLowerCase(Locale.ROOT);
        if (lower.startsWith("vlc") || lower.contains("libvlc")) return "VLC";
        if (lower.contains("home assistant") || lower.contains("homeassistant")) return "Home Assistant";
        if (lower.startsWith("curl/")) return "curl";
        if (lower.startsWith("lavf/") || lower.contains("ffmpeg")) return "FFmpeg";
        if (ua.startsWith("Mozilla/")) {
            String browser = null, system = null;
            for (String[] b : BROWSERS) if (ua.contains(b[0])) { browser = b[1]; break; }
            for (String[] s : SYSTEMS) if (ua.contains(s[0])) { system = s[1]; break; }
            if (browser != null && system != null) return browser + " · " + system;
            if (browser != null) return browser;
            if (system != null) return system;
        }
        // Anything else by its first name, such as "python-requests"
        String first = ua.split("[ /;(]")[0];
        return first.isEmpty() ? "Unknown" : first.length() > 32 ? first.substring(0, 32) : first;
    }
}
