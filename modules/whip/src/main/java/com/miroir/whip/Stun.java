package com.miroir.whip;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.zip.CRC32;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** STUN (RFC 8489) as ICE uses it (RFC 8445 7): Binding requests and answers, signed with the ICE password. */
final class Stun {
    private Stun() {}

    static final int BINDING_REQUEST = 0x0001, BINDING_SUCCESS = 0x0101, BINDING_ERROR = 0x0111;
    static final int MAGIC = 0x2112A442;
    static final int USERNAME = 0x0006, MESSAGE_INTEGRITY = 0x0008, ERROR_CODE = 0x0009, XOR_MAPPED_ADDRESS = 0x0020,
        PRIORITY = 0x0024, USE_CANDIDATE = 0x0025, FINGERPRINT = 0x8028, ICE_CONTROLLED = 0x8029, ICE_CONTROLLING = 0x802A;

    /** First byte of a STUN message (RFC 7983): 0 to 3. */
    static boolean is(byte[] b, int length) {
        return length >= 20 && (b[0] & 0xff) < 4 && ByteBuffer.wrap(b, 4, 4).getInt() == MAGIC;
    }

    static int type(byte[] b) { return (b[0] & 0xff) << 8 | (b[1] & 0xff); }

    static byte[] transaction(byte[] b) { return Arrays.copyOfRange(b, 8, 20); }

    /** A check from the agent in control, nominating the pair at once. */
    static byte[] request(byte[] transaction, String username, String pwd, long priority, long tieBreaker, boolean nominate) {
        Builder m = new Builder(BINDING_REQUEST, transaction);
        m.attr(USERNAME, username.getBytes(StandardCharsets.UTF_8));
        m.attr(PRIORITY, ByteBuffer.allocate(4).putInt((int) priority).array());
        m.attr(ICE_CONTROLLING, ByteBuffer.allocate(8).putLong(tieBreaker).array());
        if (nominate) m.attr(USE_CANDIDATE, new byte[0]);
        return m.sign(pwd);
    }

    /** The answer to the server's check: where it came from, signed with the phone's password. */
    static byte[] success(byte[] transaction, InetSocketAddress from, String pwd) {
        Builder m = new Builder(BINDING_SUCCESS, transaction);
        m.attr(XOR_MAPPED_ADDRESS, xorAddress(from, transaction));
        return m.sign(pwd);
    }

    /** The value of {@code attr} in the message, or null. */
    static byte[] attribute(byte[] b, int length, int attr) {
        int end = Math.min(length, 20 + ((b[2] & 0xff) << 8 | (b[3] & 0xff)));
        int at = 20;
        while (at + 4 <= end) {
            int type = (b[at] & 0xff) << 8 | (b[at + 1] & 0xff), len = (b[at + 2] & 0xff) << 8 | (b[at + 3] & 0xff);
            if (at + 4 + len > end) return null;
            if (type == attr) return Arrays.copyOfRange(b, at + 4, at + 4 + len);
            at += 4 + ((len + 3) & ~3);
        }
        return null;
    }

    /** Whether MESSAGE-INTEGRITY holds with {@code pwd}. */
    static boolean signed(byte[] b, int length, String pwd) {
        int end = Math.min(length, 20 + ((b[2] & 0xff) << 8 | (b[3] & 0xff)));
        int at = 20;
        while (at + 4 <= end) {
            int type = (b[at] & 0xff) << 8 | (b[at + 1] & 0xff), len = (b[at + 2] & 0xff) << 8 | (b[at + 3] & 0xff);
            if (type == MESSAGE_INTEGRITY && len == 20 && at + 24 <= end) {
                byte[] head = Arrays.copyOf(b, at);
                // The length as if the message ended after this attribute
                int fake = at + 24 - 20;
                head[2] = (byte) (fake >> 8);
                head[3] = (byte) fake;
                return java.security.MessageDigest.isEqual(hmac(pwd, head, head.length), Arrays.copyOfRange(b, at + 4, at + 24));
            }
            at += 4 + ((len + 3) & ~3);
        }
        return false;
    }

    /** The address in an XOR-MAPPED-ADDRESS, or null. */
    static InetSocketAddress mapped(byte[] b, int length) {
        byte[] v = attribute(b, length, XOR_MAPPED_ADDRESS);
        if (v == null || v.length < 8) return null;
        int port = ((v[2] & 0xff) << 8 | (v[3] & 0xff)) ^ (MAGIC >>> 16);
        byte[] ip = Arrays.copyOfRange(v, 4, v[1] == 1 ? 8 : 20);
        byte[] key = ByteBuffer.allocate(16).putInt(MAGIC).put(b, 8, 12).array();
        for (int i = 0; i < ip.length; i++) ip[i] ^= key[i];
        try {
            return new InetSocketAddress(InetAddress.getByAddress(ip), port);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    private static byte[] xorAddress(InetSocketAddress a, byte[] transaction) {
        byte[] ip = a.getAddress().getAddress();
        ByteBuffer v = ByteBuffer.allocate(4 + ip.length);
        v.put((byte) 0).put((byte) (ip.length == 4 ? 1 : 2)).putShort((short) (a.getPort() ^ (MAGIC >>> 16)));
        byte[] key = ByteBuffer.allocate(16).putInt(MAGIC).put(transaction).array();
        for (int i = 0; i < ip.length; i++) v.put((byte) (ip[i] ^ key[i]));
        return v.array();
    }

    static byte[] hmac(String pwd, byte[] data, int length) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(pwd.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            mac.update(data, 0, length);
            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class Builder {
        private final ByteBuffer b = ByteBuffer.allocate(548);

        Builder(int type, byte[] transaction) {
            b.putShort((short) type).putShort((short) 0).putInt(MAGIC).put(transaction);
        }

        void attr(int type, byte[] value) {
            b.putShort((short) type).putShort((short) value.length).put(value);
            for (int i = value.length; (i & 3) != 0; i++) b.put((byte) 0);
        }

        /** MESSAGE-INTEGRITY with {@code pwd}, then FINGERPRINT. */
        byte[] sign(String pwd) {
            length(b.position() + 24 - 20);
            byte[] mac = hmac(pwd, b.array(), b.position());
            attr(MESSAGE_INTEGRITY, mac);
            length(b.position() + 8 - 20);
            CRC32 crc = new CRC32();
            crc.update(b.array(), 0, b.position());
            attr(FINGERPRINT, ByteBuffer.allocate(4).putInt((int) crc.getValue() ^ 0x5354554e).array());
            return Arrays.copyOf(b.array(), b.position());
        }

        private void length(int n) { b.putShort(2, (short) n); }
    }
}
