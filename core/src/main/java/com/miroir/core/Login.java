package com.miroir.core;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Who may watch, for the targets that ask outside the viewer page (RTSP, ONVIF): the PIN, or a
 * user name and password; and the HTTP Basic and Digest checks they answer with.
 */
public final class Login {
    public static final String REALM = "Miroir";

    /** {@code user} null: any name will do, as with a PIN. {@code pin}: also accepted as ?pin= in the address. */
    public final String user, password;
    public final boolean pin;

    public Login(String user, String password, boolean pin) {
        this.user = user;
        this.password = password;
        this.pin = pin;
    }

    /** False when nothing is set to check against (an empty PIN, or no name and no password): then no one gets in. */
    public boolean usable() {
        boolean noPassword = password == null || password.isEmpty();
        return pin ? !noPassword : !(noPassword && (user == null || user.isEmpty()));
    }

    /** Compares in the same time whatever matches, so the time taken gives nothing away. */
    public static boolean same(String a, String b) {
        byte[] ab = (a != null ? a : "").getBytes(StandardCharsets.UTF_8);
        byte[] bb = (b != null ? b : "").getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(ab, bb);
    }

    /** An Authorization header, Basic or Digest (RFC 2617, with or without qop). */
    public static boolean credentialsOk(String authorization, String method, Login login, String nonce) {
        if (!login.usable()) return false;
        if (authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
            try {
                String creds = new String(Base64.decode(authorization.substring(6).trim(), Base64.DEFAULT), StandardCharsets.UTF_8);
                int sep = creds.indexOf(':');
                if (sep < 0) return false;
                return userOk(creds.substring(0, sep), login) & same(creds.substring(sep + 1), login.password);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        if (!authorization.regionMatches(true, 0, "Digest ", 0, 7)) return false;
        Map<String, String> p = digestParams(authorization.substring(7));
        String user = p.get("username"), uri = p.get("uri"), response = p.get("response");
        if (user == null || uri == null || response == null || !nonce.equals(p.get("nonce"))) return false;
        String ha1 = md5(user + ":" + REALM + ":" + (login.password != null ? login.password : ""));
        String ha2 = md5(method + ":" + uri);
        String qop = p.get("qop");
        String expected = qop != null
            ? md5(ha1 + ":" + nonce + ":" + p.get("nc") + ":" + p.get("cnonce") + ":" + qop + ":" + ha2)
            : md5(ha1 + ":" + nonce + ":" + ha2);
        return userOk(user, login) & same(response.toLowerCase(Locale.ROOT), expected);
    }

    private static boolean userOk(String user, Login login) {
        return login.user == null || same(user, login.user);
    }

    public static Map<String, String> digestParams(String s) {
        Map<String, String> p = new HashMap<>();
        Matcher m = Pattern.compile("(\\w+)\\s*=\\s*(?:\"([^\"]*)\"|([^,\\s]*))").matcher(s);
        while (m.find()) p.put(m.group(1).toLowerCase(Locale.ROOT), m.group(2) != null ? m.group(2) : m.group(3));
        return p;
    }

    public static String md5(String s) {
        try {
            return hex(MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        return s.toString();
    }
}
