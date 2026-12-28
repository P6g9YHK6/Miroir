package com.miroir.access;

import com.miroir.core.ErrorReporter;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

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
import java.util.Arrays;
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
 * It can follow a file elsewhere on the phone that something else renews: {@link #refresh} then
 * updates the copy kept here, which stays in use whenever that file can't be read.
 */
public final class UserCertificate {
    // Kept with the app's settings, under the names they always had
    private static final String PREFS = "miroir_settings", KEY_PASS = "https_cert_pass",
        KEY_LINK = "https_cert_link", KEY_LINK_NAME = "https_cert_link_name";

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void put(Context c, String key, String value) { prefs(c).edit().putString(key, value).apply(); }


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

    private static volatile String problem;

    private UserCertificate() {}

    public static File file(Context ctx) {
        return new File(ctx.getNoBackupFilesDir(), FILE_NAME);
    }

    public static boolean isInstalled(Context ctx) {
        return file(ctx).isFile();
    }

    /** Validates the PKCS#12 data and, if usable, stores it as the HTTPS certificate. */
    public static synchronized Info install(Context ctx, InputStream in, String password) throws IOException, GeneralSecurityException {
        return install(ctx, readAll(in), password);
    }

    private static Info install(Context ctx, byte[] data, String password) throws IOException, GeneralSecurityException {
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
        put(ctx, KEY_PASS, password);
        return info;
    }

    /** Installs the certificate in {@code uri} and keeps following that file. */
    public static synchronized Info follow(Context ctx, Uri uri, String password) throws IOException, GeneralSecurityException {
        try {
            // Or the file could only be read until the app closes
            ctx.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException e) {
            throw new IOException("The app this file is in doesn't give lasting access to it. "
                + "Choose one from the phone's storage.", e);
        }
        Info info;
        try {
            info = install(ctx, read(ctx, uri), password);
        } catch (IOException | GeneralSecurityException e) {
            if (!uri.equals(followed(ctx))) release(ctx, uri);
            throw e;
        }
        Uri before = followed(ctx);
        if (before != null && !before.equals(uri)) release(ctx, before);
        put(ctx, KEY_LINK, uri.toString());
        put(ctx, KEY_LINK_NAME, nameOf(ctx, uri));
        problem = null;
        return info;
    }

    /**
     * Takes over the followed file if it changed, and returns whether it did. Anything wrong with
     * it, such as being half written, is kept for {@link #problem} and the last version stays.
     */
    public static synchronized boolean refresh(Context ctx) {
        Uri uri = followed(ctx);
        if (uri == null) return false;
        try {
            byte[] data = read(ctx, uri);
            boolean changed = !isInstalled(ctx) || !Arrays.equals(data, installedBytes(ctx));
            if (changed) install(ctx, data, passwordOf(ctx));
            problem = null;
            return changed;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            String now = e instanceof java.io.FileNotFoundException || e instanceof SecurityException
                ? "File not found" : e.getMessage() != null ? e.getMessage() : e.toString();
            if (!now.equals(problem)) {
                ErrorReporter.get().warn(ErrorReporter.Source.HTTP_SERVER,
                    "Couldn't update the certificate from its file, using the last version: " + now);
            }
            problem = now;
            return false;
        }
    }

    /** Why the followed file couldn't be used the last time, or null. */
    public static String problem() { return problem; }

    /** The name of the followed file, or null if the certificate doesn't follow one. */
    public static String followedName(Context ctx) {
        return followed(ctx) == null ? null : prefs(ctx).getString(KEY_LINK_NAME, "");
    }

    public static synchronized void unfollow(Context ctx) {
        Uri uri = followed(ctx);
        if (uri == null) return;
        release(ctx, uri);
        put(ctx, KEY_LINK, null);
        put(ctx, KEY_LINK_NAME, null);
        problem = null;
    }

    private static Uri followed(Context ctx) {
        String uri = prefs(ctx).getString(KEY_LINK, null);
        return uri != null ? Uri.parse(uri) : null;
    }

    private static void release(Context ctx, Uri uri) {
        try {
            ctx.getContentResolver().releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Already gone
        }
    }

    private static byte[] read(Context ctx, Uri uri) throws IOException {
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Couldn't open the file");
            return readAll(in);
        }
    }

    private static String nameOf(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (RuntimeException ignored) {
            // Not every app offering files names them
        }
        String last = uri.getLastPathSegment();
        return last != null ? last.substring(last.lastIndexOf('/') + 1) : uri.toString();
    }

    public static synchronized void remove(Context ctx) {
        unfollow(ctx);
        file(ctx).delete();
        put(ctx, KEY_PASS, null);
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
        String p = prefs(ctx).getString(KEY_PASS, "");
        return p != null ? p : "";
    }

    private static KeyStore loadInstalled(Context ctx) throws IOException, GeneralSecurityException {
        return load(installedBytes(ctx), passwordOf(ctx));
    }

    private static byte[] installedBytes(Context ctx) throws IOException {
        try (InputStream in = new java.io.FileInputStream(file(ctx))) {
            return readAll(in);
        }
    }

    public static KeyStore load(byte[] data, String password) throws IOException, GeneralSecurityException {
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

    public static Info inspect(KeyStore ks) throws GeneralSecurityException {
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
