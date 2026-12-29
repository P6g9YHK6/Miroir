package com.miroir.whip;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** WHIP's HTTP (RFC 9725 4.2): the offer POSTed, a 201 with the answer and the session's URL, DELETE to end. */
final class WhipHttp {
    private WhipHttp() {}

    static final int TIMEOUT_MS = 10_000;

    /** The server said no: {@code code} is its HTTP status. */
    static final class Refused extends IOException {
        final int code;

        Refused(int code, String text) {
            super("HTTP " + code + (text.isEmpty() ? "" : ": " + text));
            this.code = code;
        }
    }

    static final class Session {
        /** Where the session lives, for DELETE; null if the server gave none. */
        final String location;
        final String answer;

        Session(String location, String answer) {
            this.location = location;
            this.answer = answer;
        }
    }

    static Session post(String endpoint, String token, String offer) throws IOException {
        URL url = new URL(endpoint);
        HttpURLConnection c = open(url, "POST", token);
        try {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/sdp");
            c.setRequestProperty("Accept", "application/sdp");
            byte[] body = offer.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(body.length);
            try (OutputStream os = c.getOutputStream()) { os.write(body); }
            int code = c.getResponseCode();
            if (code != 201 && code != 200) throw new Refused(code, firstLine(c.getErrorStream()));
            String answer = read(c.getInputStream());
            String loc = c.getHeaderField("Location");
            return new Session(loc == null || loc.isEmpty() ? null : new URL(url, loc).toString(), answer);
        } finally {
            c.disconnect();
        }
    }

    /** Ends the session; a failure only means the server ends it later by itself. */
    static void delete(String location, String token) {
        if (location == null) return;
        HttpURLConnection c = null;
        try {
            c = open(new URL(location), "DELETE", token);
            c.getResponseCode();
        } catch (IOException ignored) {
            // the server times the session out
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static HttpURLConnection open(URL url, String method, String token) throws IOException {
        String scheme = url.getProtocol();
        if (!"http".equals(scheme) && !"https".equals(scheme)) throw new IOException("Not an http(s) URL");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setInstanceFollowRedirects(true);
        c.setUseCaches(false);
        // Without a token, no Authorization at all (RFC 9725 4.7.1)
        if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream is = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 256 * 1024) throw new IOException("Answer too big");
            }
            return out.toString("UTF-8");
        }
    }

    /** The start of an error body, for the log. */
    private static String firstLine(InputStream in) {
        try {
            String s = read(in).trim();
            int nl = s.indexOf('\n');
            if (nl >= 0) s = s.substring(0, nl).trim();
            return s.length() > 120 ? s.substring(0, 120) : s;
        } catch (IOException e) {
            return "";
        }
    }
}
