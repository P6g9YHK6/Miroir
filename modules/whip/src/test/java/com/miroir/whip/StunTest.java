package com.miroir.whip;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

public class StunTest {
    /** RFC 5769 2.2: a sample IPv4 response, signed with the short-term password. */
    private static final int[] RESPONSE = {
        0x01, 0x01, 0x00, 0x3c, 0x21, 0x12, 0xa4, 0x42, 0xb7, 0xe7, 0xa7, 0x01, 0xbc, 0x34, 0xd6, 0x86,
        0xfa, 0x87, 0xdf, 0xae, 0x80, 0x22, 0x00, 0x0b, 0x74, 0x65, 0x73, 0x74, 0x20, 0x76, 0x65, 0x63,
        0x74, 0x6f, 0x72, 0x20, 0x00, 0x20, 0x00, 0x08, 0x00, 0x01, 0xa1, 0x47, 0xe1, 0x12, 0xa6, 0x43,
        0x00, 0x08, 0x00, 0x14, 0x2b, 0x91, 0xf5, 0x99, 0xfd, 0x9e, 0x90, 0xc3, 0x8c, 0x74, 0x89, 0xf9,
        0x2a, 0xf9, 0xba, 0x53, 0xf0, 0x6b, 0xe7, 0xd7, 0x80, 0x28, 0x00, 0x04, 0xc0, 0x7d, 0x4c, 0x96};
    private static final String PASSWORD = "VOkJxbRl1RmTxUk/WvJxBt";

    private static byte[] bytes(int[] v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }

    @Test public void readsTheRfcSampleResponse() throws Exception {
        byte[] r = bytes(RESPONSE);
        assertTrue(Stun.is(r, r.length));
        assertEquals(Stun.BINDING_SUCCESS, Stun.type(r));
        assertTrue(Stun.signed(r, r.length, PASSWORD));
        assertFalse(Stun.signed(r, r.length, "wrong"));
        assertEquals(new InetSocketAddress(InetAddress.getByName("192.0.2.1"), 32853), Stun.mapped(r, r.length));
    }

    @Test public void aCheckCarriesWhatIceNeeds() {
        byte[] tx = new byte[12];
        tx[0] = 7;
        byte[] m = Stun.request(tx, "remote:local", "secretsecretsecretsecret", 0x6e7fffff, 42, true);
        assertTrue(Stun.is(m, m.length));
        assertEquals(Stun.BINDING_REQUEST, Stun.type(m));
        assertArrayEquals(tx, Stun.transaction(m));
        assertEquals("remote:local", new String(Stun.attribute(m, m.length, Stun.USERNAME), StandardCharsets.UTF_8));
        assertEquals(0x6e7fffff, ByteBuffer.wrap(Stun.attribute(m, m.length, Stun.PRIORITY)).getInt());
        assertEquals(42, ByteBuffer.wrap(Stun.attribute(m, m.length, Stun.ICE_CONTROLLING)).getLong());
        assertEquals(0, Stun.attribute(m, m.length, Stun.USE_CANDIDATE).length);
        assertTrue(Stun.signed(m, m.length, "secretsecretsecretsecret"));
        // FINGERPRINT last: CRC-32 of all before it, XORed with "STUN"
        CRC32 crc = new CRC32();
        crc.update(m, 0, m.length - 8);
        assertEquals((int) crc.getValue() ^ 0x5354554e, ByteBuffer.wrap(m, m.length - 4, 4).getInt());
        assertEquals(m.length - 20, (m[2] & 0xff) << 8 | (m[3] & 0xff));
    }

    @Test public void withoutNominationNoUseCandidate() {
        byte[] m = Stun.request(new byte[12], "a:b", "p", 1, 2, false);
        assertEquals(null, Stun.attribute(m, m.length, Stun.USE_CANDIDATE));
    }

    @Test public void answersTheServersCheckWithItsAddress() throws Exception {
        InetSocketAddress from = new InetSocketAddress(InetAddress.getByName("10.0.2.2"), 8189);
        byte[] tx = new byte[12];
        for (int i = 0; i < 12; i++) tx[i] = (byte) i;
        byte[] r = Stun.success(tx, from, "phonepwd");
        assertEquals(Stun.BINDING_SUCCESS, Stun.type(r));
        assertArrayEquals(tx, Stun.transaction(r));
        assertTrue(Stun.signed(r, r.length, "phonepwd"));
        assertEquals(from, Stun.mapped(r, r.length));
    }

    @Test public void tellsStunFromMedia() {
        byte[] rtp = new byte[40];
        rtp[0] = (byte) 0x80;
        assertFalse(Stun.is(rtp, rtp.length));
        byte[] dtls = new byte[40];
        dtls[0] = 22;
        assertFalse(Stun.is(dtls, dtls.length));
    }
}
