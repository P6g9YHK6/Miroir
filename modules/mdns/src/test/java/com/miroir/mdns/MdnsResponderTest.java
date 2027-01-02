package com.miroir.mdns;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MdnsResponderTest {

    private static Inet4Address ip(String s) throws Exception {
        return (Inet4Address) InetAddress.getByName(s);
    }

    private static MdnsResponder responder(boolean https) {
        return new MdnsResponder(RuntimeEnvironment.getApplication(), "miroir", 8080, https);
    }

    @Test
    public void candidateNamesCountFromTwo() {
        assertEquals("miroir", MdnsResponder.candidateName("miroir", 0));
        assertEquals("miroir-2", MdnsResponder.candidateName("miroir", 1));
        assertEquals("miroir-3", MdnsResponder.candidateName("miroir", 2));
    }

    @Test
    public void parsesQueryWithCompressedName() {
        // Two questions: miroir.local A, then _http._tcp.local PTR whose "local" points back
        byte[] p = {
            0, 0, 0, 0, 0, 2, 0, 0, 0, 0, 0, 0,
            6, 'm', 'i', 'r', 'o', 'i', 'r', 5, 'l', 'o', 'c', 'a', 'l', 0, 0, 1, (byte) 0x80, 1,
            5, '_', 'h', 't', 't', 'p', 4, '_', 't', 'c', 'p', (byte) 0xc0, 19, 0, 12, 0, 1,
        };
        MdnsResponder.Message m = MdnsResponder.parse(p);
        assertFalse(m.response);
        assertEquals(2, m.questions.size());
        assertEquals("miroir.local", m.questions.get(0).name);
        assertEquals(MdnsResponder.TYPE_A, m.questions.get(0).type);
        assertTrue(m.questions.get(0).unicast);
        assertEquals("_http._tcp.local", m.questions.get(1).name);
        assertEquals(MdnsResponder.TYPE_PTR, m.questions.get(1).type);
        assertFalse(m.questions.get(1).unicast);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsPointerLoop() {
        byte[] p = {0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, (byte) 0xc0, 12, 0, 1, 0, 1};
        MdnsResponder.parse(p);
    }

    @Test
    public void answersAddressQueryWithOurIp() throws Exception {
        List<MdnsResponder.Record> all = responder(false).records("miroir.local", ip("192.168.1.42"), 120);
        List<MdnsResponder.Record> answers = new ArrayList<>(), extra = new ArrayList<>();
        MdnsResponder.answersFor(new MdnsResponder.Question("MIROIR.local", MdnsResponder.TYPE_A, false), all, answers, extra);
        assertEquals(1, answers.size());
        assertArrayEquals(new byte[]{(byte) 192, (byte) 168, 1, 42}, answers.get(0).data);
        assertTrue(answers.get(0).flush);
    }

    @Test
    public void serviceBrowseGetsSrvTxtAndAddressAsExtras() throws Exception {
        List<MdnsResponder.Record> all = responder(true).records("miroir-2.local", ip("10.0.0.5"), 120);
        List<MdnsResponder.Record> answers = new ArrayList<>(), extra = new ArrayList<>();
        MdnsResponder.answersFor(new MdnsResponder.Question("_https._tcp.local", MdnsResponder.TYPE_PTR, false), all, answers, extra);
        assertEquals(1, answers.size());
        assertEquals(3, extra.size());

        // The instance name carries the rename, and the SRV record points at the claimed host
        int[] pos = {0};
        assertEquals("Miroir (2)._https._tcp.local", MdnsResponder.readName(answers.get(0).data, pos));
        MdnsResponder.Record srv = null;
        for (MdnsResponder.Record r : extra) if (r.type == MdnsResponder.TYPE_SRV) srv = r;
        assertEquals(8080, ((srv.data[4] & 0xff) << 8) | (srv.data[5] & 0xff));
        int[] at = {6};
        assertEquals("miroir-2.local", MdnsResponder.readName(srv.data, at));
    }

    @Test
    public void encodedResponseParsesBack() throws Exception {
        List<MdnsResponder.Record> all = responder(false).records("miroir.local", ip("192.168.1.42"), 120);
        byte[] wire = MdnsResponder.encode(0, true, null, all, null, null);
        MdnsResponder.Message m = MdnsResponder.parse(wire);
        assertTrue(m.response);
        assertEquals(all.size(), m.records.size());
        for (int i = 0; i < all.size(); i++) {
            assertEquals(all.get(i), m.records.get(i));
            assertEquals(all.get(i).ttl, m.records.get(i).ttl);
        }
    }

    @Test
    public void ipv6AddressesAreAnsweredToo() throws Exception {
        java.net.Inet6Address v6 = (java.net.Inet6Address) InetAddress.getByName("2001:db8::1234");
        java.net.Inet6Address linkLocal = (java.net.Inet6Address) InetAddress.getByName("fe80::1234");
        List<MdnsResponder.Record> all = responder(false).records("miroir.local", ip("192.168.1.42"),
            java.util.Arrays.asList(v6, linkLocal), 120);
        List<MdnsResponder.Record> answers = new ArrayList<>(), extra = new ArrayList<>();
        MdnsResponder.answersFor(new MdnsResponder.Question("miroir.local", MdnsResponder.TYPE_AAAA, false), all, answers, extra);
        // Only the routable address: link-local ones are useless without a zone
        assertEquals(1, answers.size());
        assertArrayEquals(v6.getAddress(), answers.get(0).data);

        // Looking up the service also hands over both addresses
        answers.clear();
        MdnsResponder.answersFor(new MdnsResponder.Question("_http._tcp.local", MdnsResponder.TYPE_PTR, false), all, answers, extra);
        boolean a = false, aaaa = false;
        for (MdnsResponder.Record r : extra) {
            a |= r.type == MdnsResponder.TYPE_A;
            aaaa |= r.type == MdnsResponder.TYPE_AAAA;
        }
        assertTrue(a && aaaa);
    }

    @Test
    public void goodbyeRecordsHaveZeroTtl() throws Exception {
        for (MdnsResponder.Record r : responder(false).records("miroir.local", ip("192.168.1.42"), 0)) {
            assertEquals(0, r.ttl);
        }
    }

    @Test
    public void legacyQueryEchoesIdAndQuestion() {
        MdnsResponder.Question q = new MdnsResponder.Question("miroir.local", MdnsResponder.TYPE_A, false);
        byte[] wire = MdnsResponder.encode(0x1234, true, Collections.singletonList(q), null, null, null);
        MdnsResponder.Message m = MdnsResponder.parse(wire);
        assertEquals(0x1234, m.id);
        assertEquals("miroir.local", m.questions.get(0).name);
    }

    @Test
    public void subnetMatch() throws Exception {
        assertTrue(MdnsResponder.sameSubnet(ip("192.168.1.42"), ip("192.168.1.7"), 24));
        assertFalse(MdnsResponder.sameSubnet(ip("192.168.1.42"), ip("192.168.2.7"), 24));
        assertTrue(MdnsResponder.sameSubnet(ip("10.1.2.3"), ip("10.200.0.1"), 8));
        assertFalse(MdnsResponder.sameSubnet(ip("10.1.2.3"), ip("10.1.2.4"), 32));
    }

    @Test
    public void aFailedAnswerIsNoEnd() throws Exception {
        java.lang.reflect.Constructor<com.miroir.core.Lan.Iface> c = com.miroir.core.Lan.Iface.class.getDeclaredConstructor(
            java.net.NetworkInterface.class, Inet4Address.class, int.class, List.class);
        c.setAccessible(true);
        List<com.miroir.core.Lan.Iface> ifaces = Collections.singletonList(
            c.newInstance(null, ip("192.168.1.42"), 24, Collections.emptyList()));
        byte[] q = MdnsResponder.encode(0x1234, false,
            Collections.singletonList(new MdnsResponder.Question("miroir.local", MdnsResponder.TYPE_A, false)), null, null, null);
        java.net.MulticastSocket closed = new java.net.MulticastSocket(null);
        closed.close();
        // A one-shot resolver's question: the direct answer fails on the closed socket
        java.net.DatagramPacket pkt = new java.net.DatagramPacket(q, q.length, ip("192.168.1.7"), 40000);
        assertFalse(responder(false).reply(closed, ifaces, "miroir.local", pkt));
    }
}
