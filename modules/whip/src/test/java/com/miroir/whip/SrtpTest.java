package com.miroir.whip;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class SrtpTest {
    static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    private static final byte[] KEY = hex("E1F97A0D3E018BE0D64FA32C06DE4139"), SALT = hex("0EC675AD498AFEEBB6960B3AABE6");

    /** RFC 3711 B.3: the session keys from the master key and salt. */
    @Test public void derivesTheRfcKeys() throws Exception {
        assertArrayEquals(hex("C61E7A93744F39EE10734AFE3FF7A087"), Srtp.derive(KEY, SALT, 0, 16));
        assertArrayEquals(hex("30CBBC08863D8C85D49DB34A9AE1"), Srtp.derive(KEY, SALT, 2, 14));
        assertArrayEquals(hex("CEBE321F6FF7716B6FD4AB49AF256A156D38BAA4"), Srtp.derive(KEY, SALT, 1, 20));
    }

    private static byte[] rtp(int seq, int ssrc, int payload) {
        byte[] p = new byte[12 + payload];
        p[0] = (byte) 0x80;
        p[1] = 96;
        p[2] = (byte) (seq >> 8);
        p[3] = (byte) seq;
        Rtcp.putInt(p, 8, ssrc);
        for (int i = 12; i < p.length; i++) p[i] = (byte) i;
        return p;
    }

    /** What a receiver does by RFC 3711: the tag checks and the payload comes back, the header stays clear. */
    @Test public void aReceiverReadsWhatIsProtected() throws Exception {
        Srtp s = new Srtp(KEY, SALT);
        byte[] plain = rtp(0xfffe, 0x12345678, 100);
        byte[] p = s.protectRtp(plain, plain.length);
        assertEquals(plain.length + Srtp.TAG, p.length);
        assertArrayEquals(Arrays.copyOf(plain, 12), Arrays.copyOf(p, 12));
        assertArrayEquals(plain, decrypt(p, 0));
        // Past the wrap the rollover counter goes into the tag and the IV
        s.protectRtp(rtp(0xffff, 0x12345678, 10), 22);
        byte[] after = rtp(1, 0x12345678, 50);
        assertArrayEquals(after, decrypt(s.protectRtp(after, after.length), 1));
    }

    private static byte[] decrypt(byte[] p, int roc) throws Exception {
        byte[] key = Srtp.derive(KEY, SALT, 0, 16), auth = Srtp.derive(KEY, SALT, 1, 20), salt = Srtp.derive(KEY, SALT, 2, 14);
        int body = p.length - Srtp.TAG;
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(auth, "HmacSHA1"));
        mac.update(p, 0, body);
        mac.update(new byte[]{(byte) (roc >> 24), (byte) (roc >> 16), (byte) (roc >> 8), (byte) roc});
        assertArrayEquals(Arrays.copyOfRange(mac.doFinal(), 0, Srtp.TAG), Arrays.copyOfRange(p, body, p.length));
        long index = ((long) roc << 16) | ((p[2] & 0xff) << 8 | (p[3] & 0xff));
        byte[] iv = new byte[16];
        System.arraycopy(salt, 0, iv, 0, 14);
        for (int i = 0; i < 4; i++) iv[4 + i] ^= p[8 + i];
        for (int i = 0; i < 6; i++) iv[8 + i] ^= (byte) (index >> (40 - 8 * i));
        Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        byte[] out = Arrays.copyOf(p, body);
        c.doFinal(out, 12, body - 12, out, 12);
        return out;
    }

    @Test public void srtcpGoesBothWays() throws Exception {
        byte[] pli = new byte[12];
        pli[0] = (byte) 0x81;
        pli[1] = (byte) 206;
        pli[3] = 2;
        Rtcp.putInt(pli, 4, 1);
        Rtcp.putInt(pli, 8, 2);
        Srtp sender = new Srtp(KEY, SALT), receiver = new Srtp(KEY, SALT);
        byte[] p = sender.protectRtcp(pli, pli.length);
        assertEquals(pli.length + 4 + Srtp.TAG, p.length);
        assertArrayEquals(pli, receiver.unprotectRtcp(p, p.length));
        p[9] ^= 1;
        assertNull(receiver.unprotectRtcp(p, p.length));
    }

    /** RFC 5764 4.2: client key, server key, client salt, server salt. */
    @Test public void splitsTheExportedKeys() throws Exception {
        byte[] m = new byte[60];
        for (int i = 0; i < 60; i++) m[i] = (byte) i;
        Srtp[] asClient = Srtp.fromExport(m, true);
        byte[] pli = new byte[12];
        pli[0] = (byte) 0x81;
        pli[1] = (byte) 206;
        pli[3] = 2;
        byte[] p = asClient[0].protectRtcp(pli, 12);
        Srtp server = new Srtp(Arrays.copyOfRange(m, 0, 16), Arrays.copyOfRange(m, 32, 46));
        assertArrayEquals(pli, server.unprotectRtcp(p, p.length));
    }
}
