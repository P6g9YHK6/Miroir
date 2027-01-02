package com.miroir.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The tokens TVs load the live MP4 with instead of the PIN: one per TV, the same for its whole
 * session (Cast loads it again after a turn), gone when that TV is done.
 */
public final class TvTokens {
    private final ConcurrentHashMap<String, String> byTv = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    /** The TV's token, made on its first ask. */
    public String issue(String tv) {
        String t = byTv.get(tv);
        if (t != null) return t;
        byte[] b = new byte[16];
        random.nextBytes(b);
        String made = Login.hex(b);
        t = byTv.putIfAbsent(tv, made);
        return t != null ? t : made;
    }

    public void revoke(String tv) { byTv.remove(tv); }

    /** Whether a TV still holds this token; compared in the same time whatever matches. */
    public boolean valid(String given) {
        if (given == null) return false;
        byte[] g = given.getBytes(StandardCharsets.UTF_8);
        boolean ok = false;
        for (String t : byTv.values()) ok |= MessageDigest.isEqual(t.getBytes(StandardCharsets.UTF_8), g);
        return ok;
    }
}
