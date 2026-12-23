package com.miroir;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.miroir.NetworkGate.Kind;
import com.miroir.NetworkGate.Prefix;
import com.miroir.NetworkGate.Verdict;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public class NetworkGateTest {

    private static InetAddress ip(String s) {
        try { return InetAddress.getByName(s); } catch (Exception e) { throw new AssertionError(e); }
    }

    private static final List<Prefix> HOME = Arrays.asList(
        new Prefix(ip("192.168.1.23"), 24), new Prefix(ip("2001:db8:1:2::23"), 64), new Prefix(ip("fe80::23"), 64));

    private static Verdict decide(String from, Kind over) {
        return NetworkGate.decide(ip(from), over, HOME, NetworkGate.DEFAULT, false);
    }

    @Test public void namesNetworksLikeThePicker() {
        assertEquals(Kind.WIFI, NetworkGate.kindOf("wlan0"));
        assertEquals(Kind.ETHERNET, NetworkGate.kindOf("eth0"));
        assertEquals(Kind.HOTSPOT, NetworkGate.kindOf("ap0"));
        assertEquals(Kind.HOTSPOT, NetworkGate.kindOf("swlan0"));
        assertEquals(Kind.HOTSPOT, NetworkGate.kindOf("rndis0"));
        assertEquals(Kind.VPN, NetworkGate.kindOf("tun0"));
        assertEquals(Kind.VPN, NetworkGate.kindOf("wg0"));
        assertEquals(Kind.MOBILE, NetworkGate.kindOf("rmnet_data0"));
        assertEquals(Kind.MOBILE, NetworkGate.kindOf("v4-rmnet_data2"));
        assertEquals(Kind.MOBILE, NetworkGate.kindOf("ccmni1"));
        assertEquals(Kind.OTHER, NetworkGate.kindOf("p2p0"));
    }

    @Test public void homeViewersGetIn() {
        assertEquals(Verdict.ALLOWED, decide("192.168.1.40", Kind.WIFI));
        assertEquals(Verdict.ALLOWED, decide("10.0.0.5", Kind.ETHERNET));
        assertEquals(Verdict.ALLOWED, decide("172.20.10.2", Kind.HOTSPOT));
        assertEquals(Verdict.ALLOWED, decide("100.101.12.4", Kind.VPN));
        assertEquals(Verdict.ALLOWED, decide("fd12:3456::9", Kind.WIFI));
        assertEquals(Verdict.ALLOWED, decide("fe80::1", Kind.WIFI));
        assertEquals(Verdict.ALLOWED, decide("169.254.3.3", Kind.WIFI));
        // A global IPv6 address on the same /64, as miroir.local's AAAA answers lead to
        assertEquals(Verdict.ALLOWED, decide("2001:db8:1:2::40", Kind.WIFI));
    }

    @Test public void theInternetStaysOut() {
        assertEquals(Verdict.INTERNET, decide("203.0.113.7", Kind.WIFI));
        assertEquals(Verdict.INTERNET, decide("2001:db8:9:9::5", Kind.WIFI));
        // 100.128/9 is past the shared range
        assertEquals(Verdict.INTERNET, decide("100.128.0.1", Kind.VPN));
        // fec0::/10 isn't ULA, but Java calls it site-local: still local, harmlessly
        assertEquals(Verdict.ALLOWED, decide("fec0::1", Kind.WIFI));
        assertEquals(Verdict.INTERNET, decide("fe00::1", Kind.WIFI));
    }

    @Test public void mobileDataIsOffByDefault() {
        assertEquals(Verdict.NETWORK_OFF, decide("10.42.0.9", Kind.MOBILE));
        assertEquals(Verdict.NETWORK_OFF, decide("203.0.113.7", Kind.MOBILE));
    }

    @Test public void theInternetSwitchLetsEveryoneThroughAnAllowedNetwork() {
        Set<Kind> all = EnumSet.allOf(Kind.class);
        assertEquals(Verdict.ALLOWED, NetworkGate.decide(ip("203.0.113.7"), Kind.MOBILE, HOME, all, true));
        assertEquals(Verdict.NETWORK_OFF, NetworkGate.decide(ip("203.0.113.7"), Kind.MOBILE, HOME, NetworkGate.DEFAULT, true));
    }

    @Test public void loopbackAlwaysGetsIn() {
        Set<Kind> none = EnumSet.noneOf(Kind.class);
        assertEquals(Verdict.ALLOWED, NetworkGate.decide(ip("127.0.0.1"), Kind.OTHER, Collections.emptyList(), none, false));
        assertEquals(Verdict.ALLOWED, NetworkGate.decide(ip("::1"), Kind.OTHER, Collections.emptyList(), none, false));
        assertEquals(Verdict.ALLOWED, new NetworkGate().check(ip("127.0.0.1"), ip("127.0.0.1")));
    }

    @Test public void prefixesCompareBitByBit() {
        assertTrue(NetworkGate.samePrefix(ip("192.168.1.200"), ip("192.168.1.1"), 24));
        assertFalse(NetworkGate.samePrefix(ip("192.168.2.1"), ip("192.168.1.1"), 24));
        assertTrue(NetworkGate.samePrefix(ip("10.1.2.130"), ip("10.1.2.129"), 25));
        assertFalse(NetworkGate.samePrefix(ip("10.1.2.127"), ip("10.1.2.129"), 25));
        assertFalse(NetworkGate.samePrefix(ip("10.1.2.3"), ip("::1"), 8));
        assertFalse(NetworkGate.samePrefix(ip("10.1.2.3"), ip("10.1.2.3"), 0));
    }

    @Test public void readsAndWritesTheSetting() {
        assertEquals(EnumSet.of(Kind.WIFI, Kind.VPN), NetworkGate.parse("vpn, WiFi"));
        assertEquals(EnumSet.allOf(Kind.class), NetworkGate.parse("all"));
        assertTrue(NetworkGate.parse("none").isEmpty());
        assertNull(NetworkGate.parse("wifi,lte"));
        assertEquals("wifi,ethernet,hotspot,vpn,other", NetworkGate.DEFAULT_CSV);
        assertEquals(NetworkGate.DEFAULT, NetworkGate.parseOrDefault(null));
        assertEquals(NetworkGate.DEFAULT, NetworkGate.parseOrDefault("garbage"));
        assertEquals(NetworkGate.DEFAULT, NetworkGate.parseOrDefault(""));
        assertEquals("wifi,mobile", NetworkGate.toCsv(EnumSet.of(Kind.MOBILE, Kind.WIFI)));
    }

    @Test public void saysWhenAChangeTurnsSomeoneAway() {
        NetworkGate g = new NetworkGate();
        assertFalse(g.set(EnumSet.allOf(Kind.class), true));
        assertTrue(g.set(EnumSet.allOf(Kind.class), false));
        assertTrue(g.set(EnumSet.of(Kind.WIFI), false));
        assertFalse(g.set(EnumSet.of(Kind.WIFI, Kind.VPN), false));
    }

    @Test public void theLogSaysWhatToTurnOn() {
        assertEquals("Turned away 10.42.118.7: it came in over mobile data, which is off under Networks",
            MiroirService.turnAwayMessage(ip("10.42.118.7"), Verdict.NETWORK_OFF, Kind.MOBILE));
        assertEquals("Turned away 203.0.113.7: it's from the internet, which is off under Networks",
            MiroirService.turnAwayMessage(ip("203.0.113.7"), Verdict.INTERNET, Kind.WIFI));
    }
}
