package com.miroir;

import com.miroir.core.ErrorReporter;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Minimal mDNS responder (RFC 6762/6763): claims {@code miroir.local} (or miroir-2.local and so
 * on if that name is taken) and advertises the stream as an _http._tcp / _https._tcp service,
 * over IPv4 and IPv6.
 * Android's NsdManager can advertise a service but can't choose the host name, hence our own.
 */
final class MdnsResponder {

    static final int TYPE_A = 1, TYPE_PTR = 12, TYPE_TXT = 16, TYPE_AAAA = 28, TYPE_SRV = 33, TYPE_ANY = 255;
    private static final int CLASS_IN = 1, CLASS_TOP_BIT = 0x8000;
    private static final int MDNS_PORT = 5353;
    private static final int HOST_TTL = 120, SERVICE_TTL = 4500;
    private static final String SERVICES_META = "_services._dns-sd._udp.local";
    private static final int MAX_ATTEMPTS = 10;

    private static volatile String claimedHost;

    /** The host name in use, e.g. "miroir.local", or null when not advertising. */
    static String claimedHost() { return claimedHost; }

    private final Context ctx;
    private final String  baseName;
    private final int     port;
    private final boolean https;
    private volatile boolean running;
    private Thread thread;
    // Set while the thread listens, so stop() can wake it: the steady loop waits with no timeout
    private volatile MulticastSocket socket;
    private volatile String advertised;
    private volatile List<Iface> advertisedOn = Collections.emptyList();
    private final java.util.concurrent.atomic.AtomicBoolean saidGoodbye = new java.util.concurrent.atomic.AtomicBoolean();

    MdnsResponder(Context ctx, String baseName, int port, boolean https) {
        this.ctx = ctx.getApplicationContext();
        this.baseName = baseName;
        this.port = port;
        this.https = https;
    }

    void start() {
        running = true;
        thread = new Thread(this::run, "Mdns");
        thread.setDaemon(true);
        thread.start();
    }

    /** Returns at once; goodbye packets go out from a short thread, and the listening one exits. */
    void stop() {
        running = false;
        claimedHost = null;
        MulticastSocket s = socket;
        if (s != null) {
            Thread t = new Thread(() -> { goodbye(s); s.close(); }, "Mdns stop");
            t.setDaemon(true);
            t.start();
        }
    }

    /** The same records with a TTL of 0 make caches drop them at once. Sent once. */
    private void goodbye(MulticastSocket s) {
        String host = advertised;
        if (host == null || !saidGoodbye.compareAndSet(false, true)) return;
        for (Iface i : advertisedOn) {
            try { sendBoth(s, i, encode(0, true, null, records(host, i, 0), null, null)); }
            catch (Exception ignored) {}
        }
    }

    // ---- Network side ----------------------------------------------------------------------

    /** A network a viewer could be on, with its addresses. Either family can be missing. */
    static final class Iface {
        final NetworkInterface nif;
        final Inet4Address v4;
        final int prefix;
        final List<Inet6Address> v6;
        Iface(NetworkInterface nif, Inet4Address v4, int prefix, List<Inet6Address> v6) {
            this.nif = nif; this.v4 = v4; this.prefix = prefix; this.v6 = v6;
        }
    }

    /**
     * One dual-stack socket on both groups. Many routers pass IPv6 multicast between Wi-Fi and
     * wired clients but filter IPv4, so a responder on 224.0.0.251 alone goes unheard there;
     * answers still carry the IPv4 address too, so viewers connect as usual.
     */
    private void run() {
        WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = null;
        MulticastSocket sock = null;
        String host = null;
        List<Iface> ifaces = Collections.emptyList();
        try {
            if (wm != null) {
                lock = wm.createMulticastLock("Miroir:mdns");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
            ifaces = interfaces();
            if (ifaces.isEmpty()) {
                ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "mDNS: no multicast-capable network");
                return;
            }
            sock = new MulticastSocket(null);
            sock.setReuseAddress(true);
            sock.bind(new InetSocketAddress(MDNS_PORT));
            sock.setTimeToLive(255);
            sock.setSoTimeout(250);
            socket = sock;
            if (!running) return;
            for (Iface i : ifaces) {
                if (i.v4 != null) {
                    try { sock.joinGroup(GROUP_V4, i.nif); } catch (IOException ignored) {}
                }
                if (!i.v6.isEmpty()) {
                    try { sock.joinGroup(GROUP_V6, i.nif); } catch (IOException ignored) {}
                }
            }

            host = probe(sock, ifaces);
            if (host == null || !running) return;
            claimedHost = host;
            advertisedOn = ifaces;
            advertised = host;
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "mDNS: advertising " + host);

            // Announce twice, a second apart (RFC 6762 section 8.3)
            long nextAnnounce = 0;
            int announces = 0;
            byte[] buf = new byte[9000];
            while (running) {
                long now = System.currentTimeMillis();
                if (announces < 2 && now >= nextAnnounce) {
                    for (Iface i : ifaces) sendBoth(sock, i, encode(0, true, null, records(host, i, HOST_TTL), null, null));
                    announces++;
                    nextAnnounce = now + 1000;
                    // Announced: from now on, sleep until a question comes instead of waking 4 times a second
                    if (announces == 2) sock.setSoTimeout(0);
                }
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                try {
                    sock.receive(pkt);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                answer(sock, ifaces, host, pkt);
            }
        } catch (Exception e) {
            if (running) ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "mDNS stopped: " + e.getMessage());
        } finally {
            if (sock != null) {
                goodbye(sock);
                sock.close();
            }
            if (lock != null && lock.isHeld()) lock.release();
            if (host != null && host.equals(claimedHost)) claimedHost = null;
        }
    }

    /** Asks three times whether each candidate name is free; returns the first one nobody claims. */
    private String probe(MulticastSocket sock, List<Iface> ifaces) throws IOException {
        byte[] buf = new byte[9000];
        for (int attempt = 0; attempt < MAX_ATTEMPTS && running; attempt++) {
            String host = candidateName(baseName, attempt) + ".local";
            boolean taken = false;
            for (int round = 0; round < 3 && !taken && running; round++) {
                for (Iface i : ifaces) {
                    sendBoth(sock, i, encode(0, false,
                        Collections.singletonList(new Question(host, TYPE_ANY, true)),
                        null, addressRecords(host, i, HOST_TTL), null));
                }
                long until = System.currentTimeMillis() + 250;
                while (!taken && System.currentTimeMillis() < until) {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    try { sock.receive(pkt); } catch (SocketTimeoutException e) { break; }
                    if (isOwnAddress(pkt.getAddress(), ifaces)) continue;
                    taken = claimsName(parseOrNull(pkt), host);
                }
            }
            if (!taken) return host;
            ErrorReporter.get().info(ErrorReporter.Source.NETWORK, "mDNS: " + host + " is taken, trying another name");
        }
        return null;
    }

    private void answer(MulticastSocket sock, List<Iface> ifaces, String host, DatagramPacket pkt) throws IOException {
        InetAddress src = pkt.getAddress();
        if (isOwnAddress(src, ifaces)) return;
        Message m = parseOrNull(pkt);
        if (m == null || m.response || m.questions.isEmpty()) return;
        Iface via = ifaceFor(src, ifaces);
        List<Record> all = records(host, via, HOST_TTL);
        List<Record> answers = new ArrayList<>(), extra = new ArrayList<>();
        for (Question q : m.questions) answersFor(q, all, answers, extra);
        if (answers.isEmpty()) return;
        extra.removeAll(answers);
        boolean legacy = pkt.getPort() != MDNS_PORT;
        if (legacy) {
            // One-shot resolver (RFC 6762 section 6.7): reply to it directly, echoing id and questions
            byte[] out = encode(m.id, true, m.questions, withTtlCap(answers, 10), null, withTtlCap(extra, 10));
            sock.send(new DatagramPacket(out, out.length, src, pkt.getPort()));
        } else {
            // Answer on the family the question came in on
            send(sock, isV6(src) ? GROUP_V6 : GROUP_V4, via, encode(0, true, null, answers, null, extra));
        }
    }

    private static final InetSocketAddress GROUP_V4 = new InetSocketAddress(ip("224.0.0.251"), MDNS_PORT);
    private static final InetSocketAddress GROUP_V6 = new InetSocketAddress(ip("ff02::fb"), MDNS_PORT);

    private static InetAddress ip(String literal) {
        try { return InetAddress.getByName(literal); } catch (IOException e) { throw new IllegalStateException(e); }
    }

    private static boolean isV6(InetAddress a) { return a instanceof Inet6Address; }

    private static void sendBoth(MulticastSocket sock, Iface via, byte[] data) {
        if (via.v4 != null) {
            try { send(sock, GROUP_V4, via, data); } catch (IOException ignored) {}
        }
        if (!via.v6.isEmpty()) {
            try { send(sock, GROUP_V6, via, data); } catch (IOException ignored) {}
        }
    }

    private static void send(MulticastSocket sock, InetSocketAddress group, Iface via, byte[] data) throws IOException {
        sock.setNetworkInterface(via.nif);
        sock.send(new DatagramPacket(data, data.length, group));
    }

    /** Interfaces a viewer could be on: up, multicast-capable, not a tunnel or mobile data. */
    static List<Iface> interfaces() throws IOException {
        List<Iface> out = new ArrayList<>();
        for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            String name = nif.getName().toLowerCase(Locale.ROOT);
            if (!nif.isUp() || nif.isLoopback() || !nif.supportsMulticast()) continue;
            if (NetworkGate.isVirtual(name) || NetworkGate.isMobile(name)) continue;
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

    static boolean isOwnAddress(InetAddress a, List<Iface> ifaces) {
        for (Iface i : ifaces) {
            if (a.equals(i.v4)) return true;
            for (Inet6Address v6 : i.v6) if (Arrays.equals(v6.getAddress(), a.getAddress())) return true;
        }
        return false;
    }

    /** The interface the question came in on, so the answer carries addresses the asker can reach. */
    static Iface ifaceFor(InetAddress src, List<Iface> ifaces) {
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

    static boolean sameSubnet(Inet4Address a, Inet4Address b, int prefix) {
        if (prefix <= 0 || prefix > 32) return false;
        int mask = prefix == 32 ? -1 : ~(-1 >>> prefix);
        return (toInt(a) & mask) == (toInt(b) & mask);
    }

    private static int toInt(Inet4Address a) {
        byte[] b = a.getAddress();
        return ((b[0] & 0xff) << 24) | ((b[1] & 0xff) << 16) | ((b[2] & 0xff) << 8) | (b[3] & 0xff);
    }

    private static Message parseOrNull(DatagramPacket pkt) {
        try {
            return parse(Arrays.copyOfRange(pkt.getData(), pkt.getOffset(), pkt.getOffset() + pkt.getLength()));
        } catch (RuntimeException e) {
            return null; // malformed or truncated: not ours to fix
        }
    }

    // ---- Records -----------------------------------------------------------------------------

    static String candidateName(String base, int attempt) {
        return attempt == 0 ? base : base + "-" + (attempt + 1);
    }

    private String serviceType() { return https ? "_https._tcp.local" : "_http._tcp.local"; }

    private String instanceName(String host) {
        String label = host.substring(0, host.length() - ".local".length());
        String suffix = label.equals(baseName) ? "" : " (" + label.substring(baseName.length() + 1) + ")";
        return "Miroir" + suffix + "." + serviceType();
    }

    /** Everything this responder answers for, with the given TTL (0 for goodbye). */
    List<Record> records(String host, Inet4Address v4, List<Inet6Address> v6, int ttl) {
        String instance = instanceName(host);
        int serviceTtl = ttl == 0 ? 0 : SERVICE_TTL;
        List<Record> r = new ArrayList<>(addressRecords(host, v4, v6, ttl));
        r.add(new Record(serviceType(), TYPE_PTR, false, serviceTtl, encodeName(instance)));
        r.add(new Record(instance, TYPE_SRV, true, ttl, srvData(port, host)));
        r.add(new Record(instance, TYPE_TXT, true, serviceTtl, txtData("path=/")));
        r.add(new Record(SERVICES_META, TYPE_PTR, false, serviceTtl, encodeName(serviceType())));
        return r;
    }

    List<Record> records(String host, Inet4Address v4, int ttl) {
        return records(host, v4, Collections.<Inet6Address>emptyList(), ttl);
    }

    private List<Record> records(String host, Iface i, int ttl) { return records(host, i.v4, i.v6, ttl); }

    private static List<Record> addressRecords(String host, Iface i, int ttl) {
        return addressRecords(host, i.v4, i.v6, ttl);
    }

    /**
     * A for the IPv4 address and AAAA for each routable IPv6 one. Link-local IPv6 only carries
     * the mDNS messages: handed out as an address, most programs can't use it without a zone
     * and try it before falling back to IPv4.
     */
    static List<Record> addressRecords(String host, Inet4Address v4, List<Inet6Address> v6, int ttl) {
        List<Record> r = new ArrayList<>();
        if (v4 != null) r.add(aRecord(host, v4, ttl, true));
        for (Inet6Address a : v6) {
            if (!a.isLinkLocalAddress()) r.add(new Record(host, TYPE_AAAA, true, ttl, a.getAddress()));
        }
        return r;
    }

    static Record aRecord(String host, Inet4Address addr, int ttl, boolean flush) {
        return new Record(host, TYPE_A, flush, ttl, addr.getAddress());
    }

    /** Adds the records matching {@code q} to {@code answers}, and what a resolver will ask next to {@code extra}. */
    static void answersFor(Question q, List<Record> all, List<Record> answers, List<Record> extra) {
        for (Record r : all) {
            if (!r.name.equalsIgnoreCase(q.name) || (q.type != TYPE_ANY && q.type != r.type)) continue;
            if (!answers.contains(r)) answers.add(r);
            for (Record x : all) {
                boolean follows =
                    // PTR to an instance: its SRV, TXT and the host address
                    (r.type == TYPE_PTR && !r.name.equals(SERVICES_META) && x.type != TYPE_PTR)
                    // SRV: the host addresses
                    || (r.type == TYPE_SRV && (x.type == TYPE_A || x.type == TYPE_AAAA));
                if (follows && !extra.contains(x)) extra.add(x);
            }
        }
    }

    private static boolean claimsName(Message m, String host) {
        if (m == null || !m.response) return false;
        for (Record r : m.records) {
            if (r.name.equalsIgnoreCase(host) && (r.type == TYPE_A || r.type == TYPE_AAAA)) return true;
        }
        return false;
    }

    private static List<Record> withTtlCap(List<Record> rs, int cap) {
        List<Record> out = new ArrayList<>();
        for (Record r : rs) out.add(new Record(r.name, r.type, false, Math.min(r.ttl, cap), r.data));
        return out;
    }

    static byte[] srvData(int port, String target) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0); o.write(0); // priority
        o.write(0); o.write(0); // weight
        o.write(port >> 8); o.write(port & 0xff);
        byte[] n = encodeName(target);
        o.write(n, 0, n.length);
        return o.toByteArray();
    }

    static byte[] txtData(String... entries) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (String e : entries) {
            byte[] b = e.getBytes(StandardCharsets.UTF_8);
            o.write(b.length);
            o.write(b, 0, b.length);
        }
        return o.toByteArray();
    }

    // ---- Wire format -------------------------------------------------------------------------

    static final class Question {
        final String name;
        final int type;
        final boolean unicast;
        Question(String name, int type, boolean unicast) { this.name = name; this.type = type; this.unicast = unicast; }
    }

    static final class Record {
        final String name;
        final int type;
        final boolean flush;
        final int ttl;
        final byte[] data;
        Record(String name, int type, boolean flush, int ttl, byte[] data) {
            this.name = name; this.type = type; this.flush = flush; this.ttl = ttl; this.data = data;
        }
        @Override public boolean equals(Object o) {
            if (!(o instanceof Record)) return false;
            Record r = (Record) o;
            return r.type == type && r.name.equalsIgnoreCase(name) && Arrays.equals(r.data, data);
        }
        @Override public int hashCode() { return name.toLowerCase(Locale.ROOT).hashCode() * 31 + type; }
    }

    static final class Message {
        int id;
        boolean response;
        final List<Question> questions = new ArrayList<>();
        /** Answer, authority and additional records together. */
        final List<Record> records = new ArrayList<>();
    }

    /** Names are written uncompressed: simpler, and these packets stay far below any size limit. */
    static byte[] encode(int id, boolean response, List<Question> questions, List<Record> answers,
                         List<Record> authority, List<Record> additional) {
        questions  = questions  != null ? questions  : Collections.emptyList();
        answers    = answers    != null ? answers    : Collections.emptyList();
        authority  = authority  != null ? authority  : Collections.emptyList();
        additional = additional != null ? additional : Collections.emptyList();
        ByteArrayOutputStream o = new ByteArrayOutputStream(512);
        writeShort(o, id);
        writeShort(o, response ? 0x8400 : 0); // QR + AA for responses
        writeShort(o, questions.size());
        writeShort(o, answers.size());
        writeShort(o, authority.size());
        writeShort(o, additional.size());
        for (Question q : questions) {
            writeBytes(o, encodeName(q.name));
            writeShort(o, q.type);
            writeShort(o, CLASS_IN | (q.unicast ? CLASS_TOP_BIT : 0));
        }
        for (List<Record> section : Arrays.asList(answers, authority, additional)) {
            for (Record r : section) {
                writeBytes(o, encodeName(r.name));
                writeShort(o, r.type);
                writeShort(o, CLASS_IN | (r.flush ? CLASS_TOP_BIT : 0));
                writeShort(o, r.ttl >>> 16);
                writeShort(o, r.ttl & 0xffff);
                writeShort(o, r.data.length);
                writeBytes(o, r.data);
            }
        }
        return o.toByteArray();
    }

    static byte[] encodeName(String name) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (String label : name.split("\\.")) {
            if (label.isEmpty()) continue;
            byte[] b = label.getBytes(StandardCharsets.UTF_8);
            if (b.length > 63) throw new IllegalArgumentException("DNS label too long: " + label);
            o.write(b.length);
            o.write(b, 0, b.length);
        }
        o.write(0);
        return o.toByteArray();
    }

    static Message parse(byte[] p) {
        Message m = new Message();
        int[] pos = {12};
        if (p.length < 12) throw new IllegalArgumentException("short packet");
        m.id = u16(p, 0);
        m.response = (u16(p, 2) & 0x8000) != 0;
        int qd = u16(p, 4), rr = u16(p, 6) + u16(p, 8) + u16(p, 10);
        for (int i = 0; i < qd; i++) {
            String name = readName(p, pos);
            int type = u16(p, pos[0]), cls = u16(p, pos[0] + 2);
            pos[0] += 4;
            m.questions.add(new Question(name, type, (cls & CLASS_TOP_BIT) != 0));
        }
        for (int i = 0; i < rr; i++) {
            String name = readName(p, pos);
            int type = u16(p, pos[0]), cls = u16(p, pos[0] + 2);
            int ttl = (u16(p, pos[0] + 4) << 16) | u16(p, pos[0] + 6);
            int len = u16(p, pos[0] + 8);
            pos[0] += 10;
            if (pos[0] + len > p.length) throw new IllegalArgumentException("truncated record");
            m.records.add(new Record(name, type, (cls & CLASS_TOP_BIT) != 0, ttl,
                Arrays.copyOfRange(p, pos[0], pos[0] + len)));
            pos[0] += len;
        }
        return m;
    }

    /** Reads a possibly compressed name at pos[0] and moves pos[0] past it. */
    static String readName(byte[] p, int[] pos) {
        StringBuilder sb = new StringBuilder();
        int at = pos[0], jumps = 0;
        boolean jumped = false;
        while (true) {
            int len = p[at] & 0xff;
            if (len == 0) { at++; break; }
            if ((len & 0xc0) == 0xc0) {
                if (++jumps > 16) throw new IllegalArgumentException("name pointer loop");
                int target = ((len & 0x3f) << 8) | (p[at + 1] & 0xff);
                if (!jumped) pos[0] = at + 2;
                jumped = true;
                at = target;
                continue;
            }
            if (sb.length() > 0) sb.append('.');
            sb.append(new String(p, at + 1, len, StandardCharsets.UTF_8));
            at += 1 + len;
        }
        if (!jumped) pos[0] = at;
        return sb.toString();
    }

    private static int u16(byte[] p, int i) {
        if (i + 1 >= p.length) throw new IllegalArgumentException("truncated");
        return ((p[i] & 0xff) << 8) | (p[i + 1] & 0xff);
    }

    private static void writeShort(ByteArrayOutputStream o, int v) { o.write((v >> 8) & 0xff); o.write(v & 0xff); }
    private static void writeBytes(ByteArrayOutputStream o, byte[] b) { o.write(b, 0, b.length); }
}
