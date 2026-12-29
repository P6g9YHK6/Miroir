package com.miroir.rtmp;

import java.util.Locale;

/**
 * A server address such as {@code rtmp://a.rtmp.youtube.com/live2} or
 * {@code rtmps://live.twitch.tv:443/app}, with its stream key. Without a key, the address's last
 * part is the key, as when a whole publish address is pasted.
 */
final class RtmpUrl {
    final boolean tls;
    final String host;
    final int port;
    /** The application, everything after the host such as "live2" or "app/instance?x=y" */
    final String app;
    final String key;

    private RtmpUrl(boolean tls, String host, int port, String app, String key) {
        this.tls = tls;
        this.host = host;
        this.port = port;
        this.app = app;
        this.key = key;
    }

    /** The address connect names, without the key. */
    String tcUrl() {
        String h = host.contains(":") ? "[" + host + "]" : host;
        return (tls ? "rtmps://" : "rtmp://") + h + ":" + port + "/" + app;
    }

    /** What logs may say of it: never the key. */
    String where() { return (host.contains(":") ? "[" + host + "]" : host) + ":" + port; }

    /** Null when it isn't an RTMP address. */
    static RtmpUrl parse(String url, String key) {
        if (url == null) return null;
        url = url.trim();
        String lower = url.toLowerCase(Locale.ROOT);
        boolean tls;
        if (lower.startsWith("rtmp://")) tls = false;
        else if (lower.startsWith("rtmps://")) tls = true;
        else return null;
        String rest = url.substring(tls ? 8 : 7);
        int slash = rest.indexOf('/');
        String authority = slash < 0 ? rest : rest.substring(0, slash);
        String path = slash < 0 ? "" : rest.substring(slash + 1);
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        if (authority.contains("@")) return null;
        String host;
        int port = tls ? 443 : 1935;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0) return null;
            host = authority.substring(1, close);
            String after = authority.substring(close + 1);
            if (!after.isEmpty()) {
                if (!after.startsWith(":")) return null;
                port = port(after.substring(1));
            }
        } else {
            int colon = authority.lastIndexOf(':');
            host = colon < 0 ? authority : authority.substring(0, colon);
            if (colon >= 0) port = port(authority.substring(colon + 1));
        }
        if (host.isEmpty() || port <= 0 || path.isEmpty()) return null;
        String k = key == null ? "" : key.trim();
        if (k.isEmpty()) {
            // The key is the last part; the application is what comes before it
            int last = path.lastIndexOf('/');
            if (last <= 0) return null;
            k = path.substring(last + 1);
            path = path.substring(0, last);
        }
        return new RtmpUrl(tls, host, port, path, k);
    }

    private static int port(String s) {
        try {
            int p = Integer.parseInt(s);
            return p > 0 && p < 65536 ? p : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
