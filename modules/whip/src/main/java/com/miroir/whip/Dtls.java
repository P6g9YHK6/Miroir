package com.miroir.whip;

import java.io.IOException;

/** The DTLS side of a session (RFC 5763, 5764): the phone's certificate and the handshake, as client. */
interface Dtls {
    /** The SHA-256 fingerprint of the phone's certificate, "AB:CD:..." as SDP has it. */
    String fingerprint();

    /**
     * Shakes hands over {@code link}, refusing a server whose certificate isn't {@code peerFingerprint},
     * and gives the 60 bytes SRTP's keys come from (EXTRACTOR-dtls_srtp).
     */
    byte[] handshake(Link link, String peerFingerprint) throws IOException;

    /** The datagrams of the session that are DTLS. */
    interface Link {
        void send(byte[] data, int offset, int length) throws IOException;

        /** The next one into {@code buf}, its length; -1 after {@code waitMs} without. */
        int receive(byte[] buf, int offset, int length, int waitMs) throws IOException;

        int mtu();
    }
}
