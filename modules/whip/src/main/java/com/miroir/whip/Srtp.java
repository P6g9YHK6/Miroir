package com.miroir.whip;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * SRTP and SRTCP (RFC 3711) with AES_CM_128_HMAC_SHA1_80, the profile every WebRTC stack has.
 * One direction: keys from the DTLS exporter (RFC 5764), the phone's to send, the server's to read.
 */
final class Srtp {
    static final int TAG = 10;

    private final Cipher rtpCipher, rtcpCipher;
    private final SecretKeySpec rtpKey, rtcpKey;
    private final Mac rtpMac, rtcpMac;
    private final byte[] rtpSalt, rtcpSalt;
    private final byte[] iv = new byte[16];
    /** Per SSRC: the last sequence number sent and the rollover counter. */
    private final Map<Integer, int[]> rollover = new HashMap<>();
    private int rtcpIndex;

    Srtp(byte[] masterKey, byte[] masterSalt) throws GeneralSecurityException {
        rtpKey = new SecretKeySpec(derive(masterKey, masterSalt, 0, 16), "AES");
        rtpMac = mac(derive(masterKey, masterSalt, 1, 20));
        rtpSalt = derive(masterKey, masterSalt, 2, 14);
        rtcpKey = new SecretKeySpec(derive(masterKey, masterSalt, 3, 16), "AES");
        rtcpMac = mac(derive(masterKey, masterSalt, 4, 20));
        rtcpSalt = derive(masterKey, masterSalt, 5, 14);
        rtpCipher = Cipher.getInstance("AES/CTR/NoPadding");
        rtcpCipher = Cipher.getInstance("AES/CTR/NoPadding");
    }

    /** The sender's and the receiver's halves of the 60 exported bytes (RFC 5764 4.2). */
    static Srtp[] fromExport(byte[] material, boolean client) throws GeneralSecurityException {
        byte[] clientKey = Arrays.copyOfRange(material, 0, 16), serverKey = Arrays.copyOfRange(material, 16, 32);
        byte[] clientSalt = Arrays.copyOfRange(material, 32, 46), serverSalt = Arrays.copyOfRange(material, 46, 60);
        Srtp c = new Srtp(clientKey, clientSalt), s = new Srtp(serverKey, serverSalt);
        return client ? new Srtp[]{c, s} : new Srtp[]{s, c};
    }

    /** An RTP packet (12-byte header, no extensions) protected: a new array with the tag. */
    synchronized byte[] protectRtp(byte[] packet, int length) throws GeneralSecurityException {
        int seq = (packet[2] & 0xff) << 8 | (packet[3] & 0xff);
        int ssrc = Rtcp.getInt(packet, 8);
        int[] r = rollover.get(ssrc);
        if (r == null) rollover.put(ssrc, r = new int[]{seq, 0});
        else {
            // A wrap from near the top to near the bottom
            if (seq < r[0] && r[0] - seq > 0x8000) r[1]++;
            r[0] = seq;
        }
        long index = ((long) r[1] << 16) | seq;
        int header = 12 + 4 * (packet[0] & 0x0f);
        if ((packet[0] & 0x10) != 0 && length >= header + 4) header += 4 + 4 * ((packet[header + 2] & 0xff) << 8 | (packet[header + 3] & 0xff));
        byte[] out = Arrays.copyOf(packet, length + TAG);
        ctr(rtpCipher, rtpKey, rtpSalt, ssrc, index, out, header, length - header);
        rtpMac.update(out, 0, length);
        rtpMac.update(new byte[]{(byte) (r[1] >> 24), (byte) (r[1] >> 16), (byte) (r[1] >> 8), (byte) r[1]});
        System.arraycopy(rtpMac.doFinal(), 0, out, length, TAG);
        return out;
    }

    /** A compound RTCP packet protected, encrypted, with its index. */
    synchronized byte[] protectRtcp(byte[] packet, int length) throws GeneralSecurityException {
        int index = rtcpIndex;
        rtcpIndex = (rtcpIndex + 1) & 0x7fffffff;
        byte[] out = Arrays.copyOf(packet, length + 4 + TAG);
        ctr(rtcpCipher, rtcpKey, rtcpSalt, Rtcp.getInt(packet, 4), index, out, 8, length - 8);
        Rtcp.putInt(out, length, 0x80000000 | index);
        rtcpMac.update(out, 0, length + 4);
        System.arraycopy(rtcpMac.doFinal(), 0, out, length + 4, TAG);
        return out;
    }

    /** SRTCP from the other side, checked and decrypted; null if it doesn't check. */
    synchronized byte[] unprotectRtcp(byte[] packet, int length) throws GeneralSecurityException {
        if (length < 8 + 4 + TAG) return null;
        int body = length - 4 - TAG;
        rtcpMac.update(packet, 0, body + 4);
        byte[] tag = Arrays.copyOf(rtcpMac.doFinal(), TAG);
        if (!MessageDigest.isEqual(tag, Arrays.copyOfRange(packet, body + 4, length))) return null;
        int e = Rtcp.getInt(packet, body);
        byte[] out = Arrays.copyOf(packet, body);
        if ((e & 0x80000000) != 0) ctr(rtcpCipher, rtcpKey, rtcpSalt, Rtcp.getInt(packet, 4), e & 0x7fffffff, out, 8, body - 8);
        return out;
    }

    /** AES counter mode in place: IV = salt ^ SSRC << 64 ^ index << 16. */
    private void ctr(Cipher cipher, SecretKeySpec key, byte[] salt, int ssrc, long index, byte[] data, int offset, int length)
        throws GeneralSecurityException {
        Arrays.fill(iv, (byte) 0);
        System.arraycopy(salt, 0, iv, 0, 14);
        for (int i = 0; i < 4; i++) iv[4 + i] ^= (byte) (ssrc >> (24 - 8 * i));
        for (int i = 0; i < 6; i++) iv[8 + i] ^= (byte) (index >> (40 - 8 * i));
        cipher.init(Cipher.ENCRYPT_MODE, key, new IvParameterSpec(iv));
        cipher.doFinal(data, offset, length, data, offset);
    }

    /** The session keys from the master key and salt (RFC 3711 4.3.1), key derivation rate 0. */
    static byte[] derive(byte[] masterKey, byte[] masterSalt, int label, int length) throws GeneralSecurityException {
        byte[] x = new byte[16];
        System.arraycopy(masterSalt, 0, x, 0, 14);
        x[7] ^= (byte) label;
        Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(masterKey, "AES"), new IvParameterSpec(x));
        return c.doFinal(new byte[length]);
    }

    private static Mac mac(byte[] key) throws GeneralSecurityException {
        Mac m = Mac.getInstance("HmacSHA1");
        m.init(new SecretKeySpec(key, "HmacSHA1"));
        return m;
    }
}
