package com.miroir.plugin.srt;

import java.net.URLDecoder;
import java.util.Locale;

/**
 * srt://host:port, with ?streamid=... and ?latency=ms (as FFmpeg's, in ms). A key typed apart
 * is the stream id. A passphrase isn't supported yet: such a server would refuse the stream.
 */
final class SrtUrl {
    final String host, streamId;
    final int port, latencyMs;

    private SrtUrl(String host, int port, String streamId, int latencyMs) {
        this.host = host;
        this.port = port;
        this.streamId = streamId;
        this.latencyMs = latencyMs;
    }

    /** Null when it isn't one; the reason in {@code why}. */
    static SrtUrl parse(String url, String key, StringBuilder why) {
        String u = url == null ? "" : url.trim();
        if (!u.toLowerCase(Locale.ROOT).startsWith("srt://")) return fail(why, "Not an srt:// address");
        String rest = u.substring(6);
        String query = "";
        int q = rest.indexOf('?');
        if (q >= 0) {
            query = rest.substring(q + 1);
            rest = rest.substring(0, q);
        }
        if (rest.endsWith("/")) rest = rest.substring(0, rest.length() - 1);
        String host;
        int port;
        int colon = rest.lastIndexOf(':');
        if (rest.startsWith("[")) {
            int end = rest.indexOf(']');
            if (end < 0 || colon < end) return fail(why, "Needs a port");
            host = rest.substring(1, end);
        } else {
            if (colon <= 0) return fail(why, "Needs a port");
            host = rest.substring(0, colon);
        }
        try {
            port = Integer.parseInt(rest.substring(colon + 1));
        } catch (NumberFormatException e) {
            return fail(why, "Needs a port");
        }
        if (port < 1 || port > 65535 || host.isEmpty() || host.contains("/")) return fail(why, "Needs a host and a port");
        String streamId = "";
        int latency = 120;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String name = pair.substring(0, eq).toLowerCase(Locale.ROOT), value = decode(pair.substring(eq + 1));
            if (name.equals("streamid")) streamId = value;
            else if (name.equals("latency")) {
                try {
                    latency = Math.max(20, Math.min(8000, Integer.parseInt(value)));
                } catch (NumberFormatException ignored) {
                    // The default
                }
            } else if (name.equals("passphrase") && !value.isEmpty()) {
                return fail(why, "Passphrases aren't supported yet");
            }
        }
        if (key != null && !key.trim().isEmpty()) streamId = key.trim();
        if (streamId.length() > 512) return fail(why, "Stream id too long");
        return new SrtUrl(host, port, streamId, latency);
    }

    /** Where it goes, without the stream id, which may be secret. */
    String where() { return host + ":" + port; }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static SrtUrl fail(StringBuilder why, String reason) {
        if (why != null) why.append(reason);
        return null;
    }
}
