package com.miroir;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Which networks viewers may come in through, and whether they may come from the internet.
 * Asked once per connection, before anything is read from it: the web page, RTSP and ONVIF all
 * share the one port, so all of them follow it.
 *
 * The address picker names networks with {@link #kindOf} too, so what it lists and what gets in
 * can't disagree.
 */
final class NetworkGate {

    enum Kind {
        WIFI("wifi"), ETHERNET("ethernet"), HOTSPOT("hotspot"), VPN("vpn"), MOBILE("mobile"), OTHER("other");

        final String key;
        Kind(String key) { this.key = key; }

        static Kind of(String key) {
            for (Kind k : values()) if (k.key.equals(key)) return k;
            return null;
        }
    }

    enum Verdict { ALLOWED, NETWORK_OFF, INTERNET }

    /** Everything but mobile data: it rarely reaches anyone nearby, and it can reach the internet. */
    static final Set<Kind> DEFAULT = Collections.unmodifiableSet(
        EnumSet.of(Kind.WIFI, Kind.ETHERNET, Kind.HOTSPOT, Kind.VPN, Kind.OTHER));
    static final String DEFAULT_CSV = toCsv(DEFAULT);

    /** A network the phone is on, as an address and its prefix length. */
    static final class Prefix {
        final InetAddress address;
        final int length;
        Prefix(InetAddress address, int length) { this.address = address; this.length = length; }
    }

    private static final long CACHE_MS = 5_000;

    private static final class Seen {
        final Kind kind;
        final List<Prefix> prefixes;
        final long at;
        Seen(Kind kind, List<Prefix> prefixes, long at) { this.kind = kind; this.prefixes = prefixes; this.at = at; }
    }

    private volatile Set<Kind> allowed = DEFAULT;
    private volatile boolean internet;
    private final Map<InetAddress, Seen> seen = new HashMap<>();

    /** Returns whether anyone allowed before is now turned away. */
    boolean set(Set<Kind> networks, boolean internetAllowed) {
        Set<Kind> next = Collections.unmodifiableSet(networks.isEmpty() ? EnumSet.noneOf(Kind.class) : EnumSet.copyOf(networks));
        boolean stricter = !next.containsAll(allowed) || (internet && !internetAllowed);
        allowed = next;
        internet = internetAllowed;
        return stricter;
    }

    Set<Kind> allowed() { return allowed; }

    boolean internetAllowed() { return internet; }

    /** For a connection to {@code local}, the phone's own address it came in on, from {@code remote}. */
    Verdict check(InetAddress local, InetAddress remote) {
        if (remote == null || remote.isLoopbackAddress()) return Verdict.ALLOWED;
        Seen s = lookup(local);
        return decide(remote, s.kind, s.prefixes, allowed, internet);
    }

    /** The kind of network the phone's own address {@code local} is on. */
    Kind kindFor(InetAddress local) { return lookup(local).kind; }

    private Seen lookup(InetAddress local) {
        long now = System.nanoTime() / 1_000_000;
        synchronized (seen) {
            Seen s = local == null ? null : seen.get(local);
            if (s != null && now - s.at < CACHE_MS) return s;
        }
        Kind kind = Kind.OTHER;
        List<Prefix> prefixes = new ArrayList<>();
        try {
            NetworkInterface nif = local == null ? null : NetworkInterface.getByInetAddress(local);
            if (nif != null) {
                kind = kindOf(nif.getName());
                for (InterfaceAddress a : nif.getInterfaceAddresses()) {
                    if (a.getAddress() != null) prefixes.add(new Prefix(a.getAddress(), a.getNetworkPrefixLength()));
                }
            }
        } catch (Exception ignored) {
            // Unknown: counted as another network, with nothing nearby but private addresses
        }
        Seen s = new Seen(kind, prefixes, now);
        synchronized (seen) {
            if (seen.size() > 64) seen.clear();
            if (local != null) seen.put(local, s);
        }
        return s;
    }

    /** The whole rule, with no Android in it. */
    static Verdict decide(InetAddress remote, Kind kind, List<Prefix> prefixes, Set<Kind> allowed, boolean internet) {
        if (remote.isLoopbackAddress()) return Verdict.ALLOWED;
        if (!allowed.contains(kind)) return Verdict.NETWORK_OFF;
        if (!internet && !isLocalSource(remote, prefixes)) return Verdict.INTERNET;
        return Verdict.ALLOWED;
    }

    /**
     * A private or link-local address, or one inside a network the connection came in on (a global
     * IPv6 address on the same /64, which miroir.local's AAAA answers lead to).
     */
    static boolean isLocalSource(InetAddress remote, List<Prefix> prefixes) {
        if (isPrivate(remote)) return true;
        for (Prefix p : prefixes) if (samePrefix(remote, p.address, p.length)) return true;
        return false;
    }

    /**
     * RFC 1918, shared 100.64/10 (Tailscale and carrier NAT), link-local, loopback and IPv6 unique
     * local fc00::/7. Not isSiteLocalAddress alone: for IPv6 it only knows fec0::/10, long retired.
     */
    static boolean isPrivate(InetAddress a) {
        if (a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()) return true;
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) return (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64;
        if (a instanceof Inet6Address) return (b[0] & 0xfe) == 0xfc;
        return false;
    }

    static boolean samePrefix(InetAddress a, InetAddress b, int length) {
        byte[] x = a.getAddress(), y = b.getAddress();
        if (x.length != y.length || length <= 0 || length > x.length * 8) return false;
        int full = length / 8, rest = length % 8;
        for (int i = 0; i < full; i++) if (x[i] != y[i]) return false;
        if (rest == 0) return true;
        int mask = (0xff << (8 - rest)) & 0xff;
        return (x[full] & mask) == (y[full] & mask);
    }

    /** Tunnels a viewer on the same VPN can reach the phone through, like WireGuard's tun0. */
    static boolean isVpn(String name) {
        return name.contains("tun") || name.contains("tap") || name.contains("vpn")
            || name.contains("ppp") || name.startsWith("wg") || name.startsWith("ipsec");
    }

    /** Interfaces nobody watches through: loopback, containers, and tunnels (unless asked as {@link #isVpn}). */
    static boolean isVirtual(String name) {
        return isVpn(name) || name.contains("docker") || name.contains("veth")
            || name.equals("lo") || name.startsWith("lo:") || name.startsWith("dummy");
    }

    static boolean isMobile(String name) {
        // v4-rmnet_data0 is the IPv4 side of an IPv6-only carrier
        return name.contains("rmnet") || name.contains("ccmni") || name.startsWith("seth_") || name.startsWith("pdp")
            || name.startsWith("radio");
    }

    static Kind kindOf(String ifaceName) {
        String name = ifaceName.toLowerCase(Locale.ROOT);
        if (isVpn(name)) return Kind.VPN;
        if (name.startsWith("eth") || name.startsWith("enp") || name.startsWith("enx")) return Kind.ETHERNET;
        if (name.startsWith("wlan") || name.startsWith("wifi")) return Kind.WIFI;
        if (isMobile(name)) return Kind.MOBILE;
        // The phone's own hotspot, USB tethering and Bluetooth tethering: devices it serves
        if (name.startsWith("ap") || name.startsWith("swlan") || name.contains("softap") || name.startsWith("rndis")
            || name.startsWith("usb") || name.startsWith("ncm") || name.startsWith("bt-pan")) return Kind.HOTSPOT;
        return Kind.OTHER;
    }

    /** {@code wifi,ethernet,...} or {@code all}; null if any part isn't a network. Empty means none. */
    static Set<Kind> parse(String csv) {
        if (csv == null) return null;
        String v = csv.trim().toLowerCase(Locale.ROOT);
        if (v.equals("all")) return EnumSet.allOf(Kind.class);
        Set<Kind> out = EnumSet.noneOf(Kind.class);
        if (v.isEmpty() || v.equals("none")) return out;
        for (String part : v.split(",")) {
            Kind k = Kind.of(part.trim());
            if (k == null) return null;
            out.add(k);
        }
        return out;
    }

    /** Stored text, falling back to the default when missing or broken. */
    static Set<Kind> parseOrDefault(String csv) {
        Set<Kind> s = parse(csv);
        return s == null || s.isEmpty() ? EnumSet.copyOf(DEFAULT) : s;
    }

    static String toCsv(Set<Kind> kinds) {
        StringBuilder sb = new StringBuilder();
        for (Kind k : Kind.values()) {
            if (!kinds.contains(k)) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(k.key);
        }
        return sb.toString();
    }
}
