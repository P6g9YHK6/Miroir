package com.miroir;

import android.content.Context;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.UnrecoverableKeyException;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.security.auth.x500.X500Principal;

/**
 * An imported PKCS#12 certificate (.p12/.pfx) used for HTTPS instead of the self-signed one.
 * Kept in no-backup storage and loaded with the software keystore, not AndroidKeyStore.
 */
public final class UserCertificate {

    private static final String FILE_NAME  = "https_cert.p12";
    private static final int    MAX_BYTES  = 1024 * 1024;

    /** What the UI shows about an imported certificate. */
    public static final class Info {
        public final String       alias;
        public final String       subject;
        public final Date         notAfter;
        public final List<String> names; // DNS names and IPs it covers

        Info(String alias, String subject, Date notAfter, List<String> names) {
            this.alias = alias; this.subject = subject; this.notAfter = notAfter; this.names = names;
        }

        public boolean isExpired() { return notAfter.before(new Date()); }
    }

    private UserCertificate() {}

    static File file(Context ctx) {
        return new File(ctx.getNoBackupFilesDir(), FILE_NAME);
    }

    public static boolean isInstalled(Context ctx) {
        return file(ctx).isFile();
    }

    /** Validates the PKCS#12 data and, if usable, stores it as the HTTPS certificate. */
    public static Info install(Context ctx, InputStream in, String password) throws IOException, GeneralSecurityException {
        byte[] data = readAll(in);
        Info info = inspect(load(data, password));

        File target = file(ctx);
        File tmp = new File(target.getParentFile(), FILE_NAME + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IOException("Couldn't save the certificate");
        }
        new Settings(ctx).putString(Settings.KEY_HTTPS_CERT_PASS, password);
        return info;
    }

    public static void remove(Context ctx) {
        file(ctx).delete();
        new Settings(ctx).putString(Settings.KEY_HTTPS_CERT_PASS, null);
    }

    /** Details of the installed certificate, or null if none (or it can't be read any more). */
    public static Info installedInfo(Context ctx) {
        if (!isInstalled(ctx)) return null;
        try {
            return inspect(loadInstalled(ctx));
        } catch (Exception e) {
            return null;
        }
    }

    /** Key managers serving the installed certificate, for an SSLContext. */
    public static KeyManager[] keyManagers(Context ctx) throws IOException, GeneralSecurityException {
        String password = passwordOf(ctx);
        KeyStore ks = loadInstalled(ctx);
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, password.toCharArray());
        return kmf.getKeyManagers();
    }

    /** Alias of the key entry to serve, so a file with several entries is deterministic. */
    public static String alias(Context ctx) throws IOException, GeneralSecurityException {
        return inspect(loadInstalled(ctx)).alias;
    }

    private static String passwordOf(Context ctx) {
        String p = new Settings(ctx).getString(Settings.KEY_HTTPS_CERT_PASS, "");
        return p != null ? p : "";
    }

    private static KeyStore loadInstalled(Context ctx) throws IOException, GeneralSecurityException {
        try (InputStream in = new java.io.FileInputStream(file(ctx))) {
            return load(readAll(in), passwordOf(ctx));
        }
    }

    static KeyStore load(byte[] data, String password) throws IOException, GeneralSecurityException {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try {
            ks.load(new ByteArrayInputStream(data), password.toCharArray());
        } catch (IOException e) {
            // Turn the raw keystore errors into something a user can act on
            if (e.getCause() instanceof UnrecoverableKeyException
                    || String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT).contains("password")
                    || String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT).contains("mac")) {
                throw new IOException("Wrong password for this certificate file", e);
            }
            throw new IOException("Not a readable .p12/.pfx file. Files exported by OpenSSL 3 "
                + "may need the -legacy option on older Android versions.", e);
        }
        return ks;
    }

    static Info inspect(KeyStore ks) throws GeneralSecurityException {
        for (Enumeration<String> e = ks.aliases(); e.hasMoreElements(); ) {
            String alias = e.nextElement();
            if (!ks.isKeyEntry(alias)) continue;
            Certificate[] chain = ks.getCertificateChain(alias);
            if (chain == null || chain.length == 0 || !(chain[0] instanceof X509Certificate)) continue;
            X509Certificate cert = (X509Certificate) chain[0];
            return new Info(alias, commonName(cert), cert.getNotAfter(), subjectNames(cert));
        }
        throw new GeneralSecurityException("The file has no private key with a certificate. "
            + "Export the certificate together with its private key.");
    }

    private static String commonName(X509Certificate cert) {
        String dn = cert.getSubjectX500Principal().getName(X500Principal.RFC2253);
        for (String part : dn.split(",")) {
            if (part.startsWith("CN=")) return part.substring(3);
        }
        return dn;
    }

    private static List<String> subjectNames(X509Certificate cert) {
        List<String> names = new ArrayList<>();
        try {
            Collection<List<?>> sans = cert.getSubjectAlternativeNames();
            if (sans != null) {
                for (List<?> san : sans) {
                    // 2 = dNSName, 7 = iPAddress
                    Object type = san.get(0);
                    if ((Integer.valueOf(2).equals(type) || Integer.valueOf(7).equals(type)) && san.get(1) != null) {
                        names.add(san.get(1).toString());
                    }
                }
            }
        } catch (Exception ignored) {}
        return Collections.unmodifiableList(names);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BYTES) throw new IOException("File is too large to be a certificate");
        }
        return out.toByteArray();
    }
}
