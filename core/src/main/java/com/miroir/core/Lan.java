package com.miroir.core;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** The phone's own networks, the way viewers and NVRs reach it: for mDNS and ONVIF discovery. */
public final class Lan {
    private Lan() {}

    /** A network a viewer could be on, with its addresses. Either family can be missing. */
    public static final class Iface {
        public final NetworkInterface nif;
        public final Inet4Address v4;
        public final int prefix;
        public final List<Inet6Address> v6;
        Iface(NetworkInterface nif, Inet4Address v4, int prefix, List<Inet6Address> v6) {
            this.nif = nif; this.v4 = v4; this.prefix = prefix; this.v6 = v6;
        }
    }

    /** Interfaces a viewer could be on: up, multicast-capable, not a tunnel or mobile data. */
    public static List<Iface> interfaces() throws IOException {
        List<Iface> out = new ArrayList<>();
        for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            String name = nif.getName().toLowerCase(Locale.ROOT);
            if (!nif.isUp() || nif.isLoopback() || !nif.supportsMulticast()) continue;
            if (isVirtual(name) || isMobile(name)) continue;
            Inet4Address v4 = null;
            int prefix = 0;
            List<Inet6Address> v6 = new ArrayList<>();
            for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                InetAddress a = ia.getAddress();
                if (a instanceof Inet4Address && v4 == null) {
                    v4 = (Inet4Address) a;
                    prefix = ia.getNetworkPrefixLength();
                } else if (a instanceof Inet6Address && !a.isLoopbackAddress()) {
                    v6.add((Inet6Address) a);
                }
            }
            if (v4 != null || !v6.isEmpty()) out.add(new Iface(nif, v4, prefix, v6));
        }
        return out;
    }

    public static boolean isOwnAddress(InetAddress a, List<Iface> ifaces) {
        for (Iface i : ifaces) {
            if (a.equals(i.v4)) return true;
            for (Inet6Address v6 : i.v6) if (Arrays.equals(v6.getAddress(), a.getAddress())) return true;
        }
        return false;
    }

    /** The interface the question came in on, so the answer carries addresses the asker can reach. */
    public static Iface ifaceFor(InetAddress src, List<Iface> ifaces) {
        if (src instanceof Inet4Address) {
            for (Iface i : ifaces) if (i.v4 != null && sameSubnet(i.v4, (Inet4Address) src, i.prefix)) return i;
        } else if (src instanceof Inet6Address) {
            NetworkInterface scoped = ((Inet6Address) src).getScopedInterface();
            int scope = ((Inet6Address) src).getScopeId();
            for (Iface i : ifaces) {
                if (i.nif.equals(scoped) || (scope != 0 && i.nif.getIndex() == scope)) return i;
            }
        }
        return ifaces.get(0);
    }

    public static boolean sameSubnet(Inet4Address a, Inet4Address b, int prefix) {
        if (prefix <= 0 || prefix > 32) return false;
        int mask = prefix == 32 ? -1 : ~(-1 >>> prefix);
        return (toInt(a) & mask) == (toInt(b) & mask);
    }

    private static int toInt(Inet4Address a) {
        byte[] b = a.getAddress();
        return ((b[0] & 0xff) << 24) | ((b[1] & 0xff) << 16) | ((b[2] & 0xff) << 8) | (b[3] & 0xff);
    }

    public static boolean isVpn(String name) {
        return name.contains("tun") || name.contains("tap") || name.contains("vpn")
            || name.contains("ppp") || name.startsWith("wg") || name.startsWith("ipsec");
    }

    /** Interfaces nobody watches through: loopback, containers, and tunnels (unless asked as {@link #isVpn}). */
    public static boolean isVirtual(String name) {
        return isVpn(name) || name.contains("docker") || name.contains("veth")
            || name.equals("lo") || name.startsWith("lo:") || name.startsWith("dummy");
    }

    public static boolean isMobile(String name) {
        // v4-rmnet_data0 is the IPv4 side of an IPv6-only carrier
        return name.contains("rmnet") || name.contains("ccmni") || name.startsWith("seth_") || name.startsWith("pdp")
            || name.startsWith("radio");
    }

    /**
     * Whether a Host header names the phone in a way no outside website can: an IP address,
     * localhost, a name without a dot, or one under .local, .lan, .home.arpa, .internal or
     * Tailscale's .ts.net. A site that points its own name at the phone (DNS rebinding) never has
     * one of these. No Host at all (old clients, never a browser) passes too.
     */
    /**
     * The CORS header lines for a page of another origin, such as a printer's dashboard, that
     * reads the picture with fetch(): only when that origin is a local name too, as
     * {@link #isLocalName} has it. A website on the internet never gets them.
     */
    public static String corsFor(String origin) {
        if (origin == null || origin.isEmpty() || origin.equals("null")) return "";
        try {
            java.net.URI u = new java.net.URI(origin);
            String scheme = u.getScheme();
            if (u.getHost() == null || !("http".equals(scheme) || "https".equals(scheme))
                || !isLocalName(u.getRawAuthority())) return "";
        } catch (java.net.URISyntaxException e) {
            return "";
        }
        return "Access-Control-Allow-Origin: " + origin + "\r\nVary: Origin\r\n";
    }

    public static boolean isLocalName(String hostAndPort) {
        if (hostAndPort == null || hostAndPort.isEmpty()) return true;
        String name;
        try {
            name = new java.net.URI("http://" + hostAndPort).getHost();
        } catch (java.net.URISyntaxException e) {
            return false;
        }
        if (name == null) return false;
        name = name.toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".")) name = name.substring(0, name.length() - 1);
        return name.startsWith("[") || name.matches("\\d{1,3}(\\.\\d{1,3}){3}") || name.equals("localhost")
            || name.indexOf('.') < 0 || name.endsWith(".local") || name.endsWith(".lan")
            || name.endsWith(".home.arpa") || name.endsWith(".internal") || name.endsWith(".ts.net");
    }
}
