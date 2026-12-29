package com.miroir.whip;

import org.bouncycastle.asn1.ASN1EncodableVector;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.DERBitString;
import org.bouncycastle.asn1.DERSequence;
import org.bouncycastle.asn1.sec.SECObjectIdentifiers;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.TBSCertificate;
import org.bouncycastle.asn1.x509.Time;
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator;
import org.bouncycastle.asn1.x9.ECNamedCurveTable;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers;
import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.generators.ECKeyPairGenerator;
import org.bouncycastle.crypto.params.ECKeyGenerationParameters;
import org.bouncycastle.crypto.params.ECNamedDomainParameters;
import org.bouncycastle.crypto.params.ECPrivateKeyParameters;
import org.bouncycastle.crypto.signers.ECDSASigner;
import org.bouncycastle.crypto.signers.HMacDSAKCalculator;
import org.bouncycastle.crypto.util.SubjectPublicKeyInfoFactory;
import org.bouncycastle.tls.AlertDescription;
import org.bouncycastle.tls.Certificate;
import org.bouncycastle.tls.CertificateRequest;
import org.bouncycastle.tls.CipherSuite;
import org.bouncycastle.tls.DTLSClientProtocol;
import org.bouncycastle.tls.DatagramTransport;
import org.bouncycastle.tls.DefaultTlsClient;
import org.bouncycastle.tls.HashAlgorithm;
import org.bouncycastle.tls.ProtocolVersion;
import org.bouncycastle.tls.SRTPProtectionProfile;
import org.bouncycastle.tls.SignatureAlgorithm;
import org.bouncycastle.tls.SignatureAndHashAlgorithm;
import org.bouncycastle.tls.TlsAuthentication;
import org.bouncycastle.tls.TlsCredentials;
import org.bouncycastle.tls.TlsFatalAlert;
import org.bouncycastle.tls.TlsSRTPUtils;
import org.bouncycastle.tls.TlsServerCertificate;
import org.bouncycastle.tls.TlsUtils;
import org.bouncycastle.tls.UseSRTPData;
import org.bouncycastle.tls.crypto.TlsCertificate;
import org.bouncycastle.tls.crypto.TlsCryptoParameters;
import org.bouncycastle.tls.crypto.impl.bc.BcDefaultTlsCredentialedSigner;
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto;

import java.io.IOException;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Date;
import java.util.Hashtable;
import java.util.Locale;

/** DTLS 1.2 by Bouncy Castle, with a self-signed ECDSA P-256 certificate made for each session. */
final class BcDtls implements Dtls {
    static final String EXPORTER = "EXTRACTOR-dtls_srtp";
    private static final int HANDSHAKE_MS = 10_000;

    private final SecureRandom random = new SecureRandom();
    private final BcTlsCrypto crypto = new BcTlsCrypto(random);
    private final ECPrivateKeyParameters key;
    private final byte[] certificate;

    BcDtls() throws IOException {
        X9ECParameters curve = ECNamedCurveTable.getByName("secp256r1");
        ECKeyPairGenerator g = new ECKeyPairGenerator();
        g.init(new ECKeyGenerationParameters(new ECNamedDomainParameters(SECObjectIdentifiers.secp256r1, curve), random));
        AsymmetricCipherKeyPair pair = g.generateKeyPair();
        key = (ECPrivateKeyParameters) pair.getPrivate();

        V3TBSCertificateGenerator tbs = new V3TBSCertificateGenerator();
        X500Name name = new X500Name("CN=Miroir");
        long now = System.currentTimeMillis();
        tbs.setSerialNumber(new ASN1Integer(new BigInteger(63, random)));
        tbs.setIssuer(name);
        tbs.setSubject(name);
        tbs.setStartDate(new Time(new Date(now - 86_400_000L)));
        tbs.setEndDate(new Time(new Date(now + 30 * 86_400_000L)));
        AlgorithmIdentifier alg = new AlgorithmIdentifier(X9ObjectIdentifiers.ecdsa_with_SHA256);
        tbs.setSignature(alg);
        tbs.setSubjectPublicKeyInfo(SubjectPublicKeyInfoFactory.createSubjectPublicKeyInfo(pair.getPublic()));
        TBSCertificate t = tbs.generateTBSCertificate();
        byte[] body = t.getEncoded("DER");
        SHA256Digest d = new SHA256Digest();
        d.update(body, 0, body.length);
        byte[] hash = new byte[32];
        d.doFinal(hash, 0);
        ECDSASigner signer = new ECDSASigner(new HMacDSAKCalculator(new SHA256Digest()));
        signer.init(true, key);
        BigInteger[] rs = signer.generateSignature(hash);
        ASN1EncodableVector sig = new ASN1EncodableVector();
        sig.add(new ASN1Integer(rs[0]));
        sig.add(new ASN1Integer(rs[1]));
        ASN1EncodableVector cert = new ASN1EncodableVector();
        cert.add(t);
        cert.add(alg);
        cert.add(new DERBitString(new DERSequence(sig).getEncoded("DER")));
        certificate = new DERSequence(cert).getEncoded("DER");
    }

    @Override public String fingerprint() { return fingerprint(certificate); }

    static String fingerprint(byte[] der) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(der);
            StringBuilder s = new StringBuilder();
            for (byte b : h) {
                if (s.length() > 0) s.append(':');
                s.append(String.format(Locale.ROOT, "%02X", b & 0xff));
            }
            return s.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override public byte[] handshake(Link link, String peerFingerprint) throws IOException {
        Client client = new Client(peerFingerprint);
        new DTLSClientProtocol().connect(client, new DatagramTransport() {
            @Override public int getReceiveLimit() { return 1500; }
            @Override public int getSendLimit() { return link.mtu(); }
            @Override public int receive(byte[] buf, int off, int len, int waitMillis) throws IOException {
                return link.receive(buf, off, len, waitMillis);
            }
            @Override public void send(byte[] buf, int off, int len) throws IOException { link.send(buf, off, len); }
            @Override public void close() {}
        });
        if (client.keys == null) throw new IOException("DTLS gave no SRTP keys");
        return client.keys;
    }

    private final class Client extends DefaultTlsClient {
        private final String peerFingerprint;
        byte[] keys;

        Client(String peerFingerprint) {
            super(crypto);
            this.peerFingerprint = peerFingerprint;
        }

        @Override protected ProtocolVersion[] getSupportedVersions() { return ProtocolVersion.DTLSv12.only(); }

        @Override protected int[] getSupportedCipherSuites() {
            return new int[]{CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256, CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384, CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256, CipherSuite.TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA, CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA};
        }

        @Override public int getHandshakeTimeoutMillis() { return HANDSHAKE_MS; }

        @SuppressWarnings({"rawtypes", "unchecked"})
        @Override public Hashtable getClientExtensions() throws IOException {
            Hashtable ext = super.getClientExtensions();
            TlsSRTPUtils.addUseSRTPExtension(ext,
                new UseSRTPData(new int[]{SRTPProtectionProfile.SRTP_AES128_CM_HMAC_SHA1_80}, TlsUtils.EMPTY_BYTES));
            return ext;
        }

        @SuppressWarnings("rawtypes")
        @Override public void processServerExtensions(Hashtable ext) throws IOException {
            super.processServerExtensions(ext);
            UseSRTPData srtp = TlsSRTPUtils.getUseSRTPExtension(ext);
            if (srtp == null || srtp.getProtectionProfiles().length != 1
                || srtp.getProtectionProfiles()[0] != SRTPProtectionProfile.SRTP_AES128_CM_HMAC_SHA1_80) {
                throw new TlsFatalAlert(AlertDescription.illegal_parameter);
            }
        }

        @Override public TlsAuthentication getAuthentication() {
            return new TlsAuthentication() {
                /** Not a CA's: the fingerprint the answer gave over HTTPS vouches for it. */
                @Override public void notifyServerCertificate(TlsServerCertificate server) throws IOException {
                    Certificate chain = server.getCertificate();
                    if (chain == null || chain.isEmpty()
                        || !fingerprint(chain.getCertificateAt(0).getEncoded()).equalsIgnoreCase(peerFingerprint)) {
                        throw new TlsFatalAlert(AlertDescription.bad_certificate);
                    }
                }

                @Override public TlsCredentials getClientCredentials(CertificateRequest request) throws IOException {
                    TlsCertificate c = crypto.createCertificate(certificate);
                    return new BcDefaultTlsCredentialedSigner(new TlsCryptoParameters(context), crypto, key,
                        new Certificate(new TlsCertificate[]{c}), new SignatureAndHashAlgorithm(HashAlgorithm.sha256, SignatureAlgorithm.ecdsa));
                }
            };
        }

        @Override public void notifyHandshakeComplete() throws IOException {
            super.notifyHandshakeComplete();
            keys = context.exportKeyingMaterial(EXPORTER, null, 60);
        }
    }
}
