package com.miroir.onvif;

import com.miroir.core.Lan;

import com.miroir.core.ErrorReporter;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ONVIF discovery (WS-Discovery over UDP 3702): NVRs and camera apps send a Probe to the whole
 * network, and the phone answers with the address of its ONVIF service, so they can add it by
 * themselves. It also says Hello when it starts and Bye when it stops.
 */
final class WsDiscovery {
    // Compiled once: asked for every multicast message on the network
    private static final Pattern PROBE = Pattern.compile("<(\\w+:)?Probe[\\s>/]");
    private static final Pattern TYPES_IN = Pattern.compile("<(?:\\w+:)?Types[^>]*>([^<]*)</");


    static final int PORT = 3702;
    private static final InetSocketAddress GROUP = new InetSocketAddress(ip("239.255.255.250"), PORT);
    private static final String TYPES = "dn:NetworkVideoTransmitter tds:Device";

    private final Context ctx;
    private final String endpoint;
    private final String scheme;
    private final int port;
    private final String model;
    private volatile boolean running;
    // Set while the thread listens, so stop() can wake it: the loop waits with no timeout
    private volatile MulticastSocket socket;
    private volatile List<Lan.Iface> announcedOn = Collections.emptyList();
    private final java.util.concurrent.atomic.AtomicBoolean saidBye = new java.util.concurrent.atomic.AtomicBoolean();

    /** {@code deviceId} a UUID that stays the same, so an NVR knows the phone again. */
    WsDiscovery(Context ctx, String deviceId, boolean https, int port, String model) {
        this.ctx = ctx.getApplicationContext();
        this.endpoint = "urn:uuid:" + deviceId;
        this.scheme = https ? "https" : "http";
        this.port = port;
        this.model = model;
    }

    void start() {
        running = true;
        Thread t = new Thread(this::run, "WsDiscovery");
        t.setDaemon(true);
        t.start();
    }

    /** Returns at once; Bye goes out from a short thread, and the listening one exits. */
    void stop() {
        running = false;
        MulticastSocket s = socket;
        if (s != null) {
            Thread t = new Thread(() -> { bye(s); s.close(); }, "WsDiscovery stop");
            t.setDaemon(true);
            t.start();
        }
    }

    private void bye(MulticastSocket s) {
        if (!saidBye.compareAndSet(false, true)) return;
        for (Lan.Iface i : announcedOn) {
            try { announce(s, i, false); } catch (Exception ignored) {}
        }
    }

    private static InetAddress ip(String literal) {
        try { return InetAddress.getByName(literal); } catch (IOException e) { throw new IllegalStateException(e); }
    }

    private void run() {
        WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = null;
        MulticastSocket sock = null;
        List<Lan.Iface> ifaces = Collections.emptyList();
        try {
            if (wm != null) {
                lock = wm.createMulticastLock("Miroir:onvif");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
            ifaces = Lan.interfaces();
            sock = new MulticastSocket(null);
            sock.setReuseAddress(true);
            sock.bind(new InetSocketAddress(PORT));
            sock.setTimeToLive(1);
            // No timeout: it sleeps until a message comes, and stop() closes the socket to wake it
            sock.setSoTimeout(0);
            socket = sock;
            if (!running) return;
            boolean joined = false;
            for (Lan.Iface i : ifaces) {
                if (i.v4 == null) continue;
                try { sock.joinGroup(GROUP, i.nif); joined = true; } catch (IOException ignored) {}
            }
            if (!joined) {
                ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "ONVIF discovery: no network to listen on");
                return;
            }
            for (Lan.Iface i : ifaces) announce(sock, i, true);
            announcedOn = ifaces;
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "ONVIF discovery on");
            byte[] buf = new byte[16 * 1024];
            while (running) {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                try {
                    sock.receive(pkt);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                if (Lan.isOwnAddress(pkt.getAddress(), ifaces)) continue;
                String msg = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), StandardCharsets.UTF_8);
                if (!wantsUs(msg)) continue;
                Lan.Iface via = Lan.ifaceFor(pkt.getAddress(), ifaces);
                if (via.v4 == null) continue;
                byte[] reply = probeMatches(messageId(msg), endpoint, xaddr(via), scopes(model)).getBytes(StandardCharsets.UTF_8);
                reply(sock, reply, pkt.getAddress(), pkt.getPort());
            }
        } catch (Exception e) {
            if (running) ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "ONVIF discovery stopped: " + e.getMessage());
        } finally {
            if (sock != null) {
                bye(sock);
                sock.close();
            }
            if (lock != null && lock.isHeld()) lock.release();
        }
    }

    /** False when it couldn't go out: one failed send (the network changing) doesn't end discovery. */
    static boolean reply(java.net.DatagramSocket sock, byte[] data, InetAddress to, int port) {
        try {
            sock.send(new DatagramPacket(data, data.length, to, port));
            return true;
        } catch (IOException e) {
            if (!sock.isClosed()) ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "ONVIF discovery: answer not sent: " + e.getMessage());
            return false;
        }
    }

    private String xaddr(Lan.Iface i) {
        return scheme + "://" + i.v4.getHostAddress() + ":" + port + "/onvif/device_service";
    }

    private void announce(MulticastSocket sock, Lan.Iface i, boolean hello) throws IOException {
        if (i.v4 == null) return;
        byte[] data = (hello ? hello(endpoint, xaddr(i), scopes(model)) : bye(endpoint)).getBytes(StandardCharsets.UTF_8);
        sock.setNetworkInterface(i.nif);
        sock.send(new DatagramPacket(data, data.length, GROUP));
    }

    // ---- Messages ------------------------------------------------------------------------------

    private static final String ENVELOPE_OPEN = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        + "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\""
        + " xmlns:a=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\""
        + " xmlns:d=\"http://schemas.xmlsoap.org/ws/2005/04/discovery\""
        + " xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\""
        + " xmlns:tds=\"http://www.onvif.org/ver10/device/wsdl\">";

    /** A Probe (not the phone's own ProbeMatches) for any device, or for a camera. */
    static boolean wantsUs(String msg) {
        if (!PROBE.matcher(msg).find()) return false;
        Matcher types = TYPES_IN.matcher(msg);
        if (!types.find()) return true;
        String wanted = types.group(1).trim();
        if (wanted.isEmpty()) return true;
        for (String t : wanted.split("\\s+")) {
            String local = t.substring(t.indexOf(':') + 1);
            if (local.equals("NetworkVideoTransmitter") || local.equals("Device")) return true;
        }
        return false;
    }

    static String messageId(String msg) {
        Matcher m = Pattern.compile("<(?:\\w+:)?MessageID[^>]*>\\s*([^<\\s]+)\\s*</").matcher(msg);
        return m.find() ? m.group(1) : "";
    }

    static String scopes(String model) {
        return "onvif://www.onvif.org/type/video_encoder onvif://www.onvif.org/type/NetworkVideoTransmitter"
            + " onvif://www.onvif.org/Profile/Streaming onvif://www.onvif.org/name/Miroir"
            + " onvif://www.onvif.org/hardware/" + Onvif.scopeSafe(model) + " onvif://www.onvif.org/location/";
    }

    private static String header(String action, String relatesTo, String to) {
        return "<s:Header><a:MessageID>urn:uuid:" + UUID.randomUUID() + "</a:MessageID>"
            + (relatesTo != null ? "<a:RelatesTo>" + Onvif.xml(relatesTo) + "</a:RelatesTo>" : "")
            + "<a:To>" + to + "</a:To>"
            + "<a:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/" + action + "</a:Action>"
            + "<d:AppSequence InstanceId=\"" + (System.currentTimeMillis() / 1000) + "\" MessageNumber=\"1\"/>"
            + "</s:Header>";
    }

    private static String about(String endpoint, String xaddr, String scopes) {
        return "<a:EndpointReference><a:Address>" + endpoint + "</a:Address></a:EndpointReference>"
            + "<d:Types>" + TYPES + "</d:Types>"
            + "<d:Scopes>" + Onvif.xml(scopes) + "</d:Scopes>"
            + (xaddr != null ? "<d:XAddrs>" + Onvif.xml(xaddr) + "</d:XAddrs>" : "")
            + "<d:MetadataVersion>1</d:MetadataVersion>";
    }

    static String probeMatches(String relatesTo, String endpoint, String xaddr, String scopes) {
        return ENVELOPE_OPEN
            + header("ProbeMatches", relatesTo, "http://schemas.xmlsoap.org/ws/2004/08/addressing/role/anonymous")
            + "<s:Body><d:ProbeMatches><d:ProbeMatch>" + about(endpoint, xaddr, scopes)
            + "</d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>";
    }

    static String hello(String endpoint, String xaddr, String scopes) {
        return ENVELOPE_OPEN + header("Hello", null, "urn:schemas-xmlsoap-org:ws:2005:04:discovery")
            + "<s:Body><d:Hello>" + about(endpoint, xaddr, scopes) + "</d:Hello></s:Body></s:Envelope>";
    }

    static String bye(String endpoint) {
        return ENVELOPE_OPEN + header("Bye", null, "urn:schemas-xmlsoap-org:ws:2005:04:discovery")
            + "<s:Body><d:Bye><a:EndpointReference><a:Address>" + endpoint
            + "</a:Address></a:EndpointReference></d:Bye></s:Body></s:Envelope>";
    }
}
