package com.miroir.core;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Slows down guessing: an address that tries too many different wrong PINs or logins is
 * refused for a while, even with the right one. Lives as long as the service, so stopping
 * and starting the stream lifts every block.
 */
public final class AuthLimiter {

    public interface Clock { long now(); }

    public static final int MAX_WRONG = 10;
    public static final long BLOCK_MS  = 5 * 60_000;
    private static final int MAX_ADDRESSES = 1000;

    private static final class Entry {
        // Distinct values: a page left open with an old PIN repeats the same one every 2 s
        final Set<String> wrong = new HashSet<>();
        long lastWrong;
        long blockedUntil;
    }

    private final Clock clock;
    // In order of last wrong try, so the stalest address goes first when full
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(16, 0.75f, false);

    public AuthLimiter(Clock clock) { this.clock = clock; }

    /** IPv6 hosts pick their own address within a /64, so they count as one. */
    public static String keyFor(InetAddress address) {
        if (address == null) return "?";
        byte[] raw = address.getAddress();
        if (address instanceof Inet6Address) raw = Arrays.copyOf(raw, 8);
        return Arrays.toString(raw);
    }

    /** How long the address is still blocked, 0 if it isn't. */
    public synchronized long blockedMs(String key) {
        Entry e = entries.get(key);
        return e == null ? 0 : Math.max(0, e.blockedUntil - clock.now());
    }

    /** Records a wrong PIN or login and returns how long the address is now blocked, 0 if it isn't. */
    public synchronized long wrong(String key, String value) {
        long now = clock.now();
        Entry e = entries.remove(key);
        if (e == null || isStale(e, now)) e = new Entry();
        e.wrong.add(value);
        e.lastWrong = now;
        if (e.wrong.size() >= MAX_WRONG) {
            e.blockedUntil = now + BLOCK_MS;
            e.wrong.clear();
        }
        if (entries.size() >= MAX_ADDRESSES) evict(now);
        entries.put(key, e);
        return Math.max(0, e.blockedUntil - now);
    }

    /** Forgets the address's wrong tries after a right one. */
    public synchronized void right(String key) { entries.remove(key); }

    private static boolean isStale(Entry e, long now) {
        return now - e.lastWrong >= BLOCK_MS && now >= e.blockedUntil;
    }

    private void evict(long now) {
        for (Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator(); it.hasNext(); ) {
            if (isStale(it.next().getValue(), now)) it.remove();
        }
        if (entries.size() >= MAX_ADDRESSES) {
            Iterator<String> it = entries.keySet().iterator();
            it.next();
            it.remove();
        }
    }
}
