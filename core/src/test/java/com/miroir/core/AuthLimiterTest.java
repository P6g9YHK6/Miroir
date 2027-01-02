package com.miroir.core;

import org.junit.Test;

import java.net.InetAddress;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

public class AuthLimiterTest {

    private long now = 1000;
    private final AuthLimiter limiter = new AuthLimiter(() -> now);

    private long tryWrong(String key, int from, int count) {
        long blocked = 0;
        for (int i = from; i < from + count; i++) blocked = limiter.wrong(key, "pin" + i);
        return blocked;
    }

    @Test
    public void tenthWrongPinBlocksForFiveMinutes() {
        assertEquals(0, tryWrong("a", 0, 9));
        assertEquals(0, limiter.blockedMs("a"));
        assertEquals(300_000, tryWrong("a", 9, 1));
        now += 299_999;
        assertEquals(1, limiter.blockedMs("a"));
        now += 1;
        assertEquals(0, limiter.blockedMs("a"));
        // And the count starts over
        assertEquals(0, tryWrong("a", 20, 9));
        assertEquals(300_000, tryWrong("a", 29, 1));
    }

    @Test
    public void repeatingTheSameWrongPinCountsOnce() {
        for (int i = 0; i < 100; i++) assertEquals(0, limiter.wrong("a", "old"));
        assertEquals(0, tryWrong("a", 0, 8));
        assertEquals(300_000, tryWrong("a", 8, 1));
    }

    @Test
    public void staleDigestCountsOnceUpToTheCap() {
        for (int i = 1; i < AuthLimiter.MAX_DIGEST; i++) assertEquals(0, limiter.wrong("a", "digest:nvr", true));
        assertEquals(300_000, limiter.wrong("a", "digest:nvr", true));
        now += AuthLimiter.BLOCK_MS;
        assertEquals(0, limiter.blockedMs("a"));
        // Other names still count as different tries
        for (int i = 0; i < 9; i++) assertEquals(0, limiter.wrong("a", "digest:u" + i, true));
        assertEquals(300_000, limiter.wrong("a", "digest:u9", true));
    }

    @Test
    public void rightPinClearsTheCount() {
        tryWrong("a", 0, 9);
        limiter.right("a");
        assertEquals(0, tryWrong("a", 0, 9));
    }

    @Test
    public void addressesAreCountedSeparately() {
        tryWrong("a", 0, 10);
        assertEquals(0, limiter.blockedMs("b"));
        assertEquals(0, limiter.wrong("b", "x"));
    }

    @Test
    public void oldTriesAreForgotten() {
        tryWrong("a", 0, 9);
        now += AuthLimiter.BLOCK_MS;
        assertEquals(0, tryWrong("a", 9, 1));
    }

    @Test
    public void fullTableKeepsTheNewestAddresses() {
        tryWrong("blocked", 0, 10);
        for (int i = 0; i < 999; i++) limiter.wrong("h" + i, "x");
        assertNotEquals(0, limiter.blockedMs("blocked"));
        for (int i = 0; i < 5000; i++) limiter.wrong("more" + i, "x");
        assertEquals(0, limiter.blockedMs("blocked"));
    }

    @Test
    public void ipv6CountsPerNetworkAndIpv4PerAddress() throws Exception {
        assertEquals(key("2001:db8:1:2::1"), key("2001:db8:1:2:ffff::9"));
        assertNotEquals(key("2001:db8:1:2::1"), key("2001:db8:1:3::1"));
        assertNotEquals(key("192.168.1.4"), key("192.168.1.5"));
    }

    private static String key(String ip) throws Exception {
        return AuthLimiter.keyFor(InetAddress.getByName(ip));
    }
}
