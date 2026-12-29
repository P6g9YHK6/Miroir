package com.miroir.access;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import com.miroir.core.Access;
import com.miroir.core.AuthLimiter;
import com.miroir.core.ErrorReporter;
import com.miroir.core.Login;

import java.io.IOException;
import java.math.BigInteger;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Calendar;
import java.util.Enumeration;
import java.util.Map;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.security.auth.x500.X500Principal;

/** The PIN or login, the lockout of whoever keeps guessing, and HTTPS. */
public final class AccessModule implements Access {
    private static final String KEY_ALIAS = "airscreen_https_key_v6";
    private volatile AuthLimiter limiter = new AuthLimiter(android.os.SystemClock::elapsedRealtime);


    @Override public String id() { return "access"; }
    @Override public String label() { return "PIN, login"; }
    @Override public String note() { return https() ? "lockout, HTTPS" : "lockout"; }
    @Override public AuthLimiter limiter() { return limiter; }

    /** A new service starts with nobody locked out, as it always has. */
    @Override public void attach(com.miroir.core.Hub hub) { limiter = new AuthLimiter(android.os.SystemClock::elapsedRealtime); }
    /** Every build but Light serves HTTPS too. */
    @Override public boolean https() { return !com.miroir.core.AppInfo.light; }

    @Override public Answer check(Login login, String client, boolean page, String path, String query, Map<String, String> headers) {
        if (login == null) return new Answer(Verdict.LET, false, 0);
        AuthLimiter limiter = this.limiter;
        long blocked = limiter.blockedMs(client);
        String tried = null;
        if (blocked == 0) {
            if (authorized(login, query, headers)) {
                // Not for every request: a viewer's pings would keep wiping the count
                // of someone guessing from the same address
                if (page) limiter.right(client);
                return new Answer(Verdict.LET, false, 0);
            }
            tried = tried(login, query, headers);
            if (tried != null) {
                blocked = limiter.wrong(client, tried);
                if (blocked > 0) {
                    ErrorReporter.get().warn(ErrorReporter.Source.NETWORK, "Too many wrong PINs or logins from "
                        + client + ", blocked for " + AuthLimiter.BLOCK_MS / 60_000 + " minutes");
                }
            }
        }
        boolean wrong = tried != null;
        if (page && login.pin) return new Answer(Verdict.LOGIN_PAGE, wrong, blocked);
        if (blocked > 0) return new Answer(Verdict.BLOCKED, wrong, blocked);
        // NVRs and Home Assistant only send their login when asked; the PIN is the password
        if (login.pin && "/snapshot.jpg".equals(path)) return new Answer(Verdict.ASK_LOGIN, wrong, 0);
        return new Answer(Verdict.REFUSE, wrong, 0);
    }

    @Override public boolean authorized(Login login, String query, Map<String, String> headers) {
        if (login == null) return true;
        String authz = headers.get("authorization");
        if (login.pin) {
            if (login.password == null || login.password.isEmpty()) return false;
            // Camera tools can't put it in the address: a password with any name does too
            return Login.same(param(query, "pin"), login.password) | Login.same(basicPassword(authz), login.password);
        }
        if ((login.user == null || login.user.isEmpty()) && (login.password == null || login.password.isEmpty())) return false;
        if (authz == null || !authz.regionMatches(true, 0, "Basic ", 0, 6)) return false;
        try {
            String creds = new String(Base64.decode(authz.substring(6), Base64.DEFAULT), StandardCharsets.UTF_8);
            int sep = creds.indexOf(':');
            if (sep < 0) return false;
            return Login.same(creds.substring(0, sep), login.user) & Login.same(creds.substring(sep + 1), login.password);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** The PIN or login a request came with, or null if it had none. */
    static String tried(Login login, String query, Map<String, String> headers) {
        String tried = login.pin ? param(query, "pin") : null;
        if (tried == null || tried.isEmpty()) tried = headers.get("authorization");
        return tried == null || tried.isEmpty() ? null : tried;
    }

    /** The password of a Basic login, or null without one. */
    public static String basicPassword(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Basic ", 0, 6)) return null;
        try {
            String creds = new String(Base64.decode(authorization.substring(6), Base64.DEFAULT), StandardCharsets.UTF_8);
            int sep = creds.indexOf(':');
            return sep >= 0 ? creds.substring(sep + 1) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String param(String query, String key) {
        if (query == null || query.isEmpty()) return null;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            if (k.equals(key)) return eq >= 0 ? pair.substring(eq + 1) : "";
        }
        return null;
    }

    @Override public SSLSocketFactory selfSigned(boolean fresh) throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (fresh) {
            try { ks.deleteEntry(KEY_ALIAS); } catch (GeneralSecurityException ignored) {}
        }
        makeKey(ks);
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, null);
        return tls(kmf.getKeyManagers(), KEY_ALIAS);
    }

    @Override public SSLSocketFactory imported(Context c) throws GeneralSecurityException, IOException {
        return tls(UserCertificate.keyManagers(c), UserCertificate.alias(c));
    }

    private static void makeKey(KeyStore ks) throws GeneralSecurityException {
        // Remove keys left under older aliases
        try {
            Enumeration<String> aliases = ks.aliases();
            while (aliases.hasMoreElements()) {
                String alias = aliases.nextElement();
                if (alias.startsWith("airscreen_https_key") && !alias.equals(KEY_ALIAS)) ks.deleteEntry(alias);
            }
        } catch (GeneralSecurityException ignored) {}
        if (ks.containsAlias(KEY_ALIAS)) return;

        Calendar notBefore = Calendar.getInstance();
        Calendar notAfter  = Calendar.getInstance();
        notAfter.add(Calendar.YEAR, 30);
        KeyPairGenerator kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore");
        kpg.initialize(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(2048)
            // Conscrypt hashes the TLS transcript itself and signs it raw (NONEwithRSA)
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
            // PKCS1 only: allowing PSS makes the self-signed cert use RSASSA-PSS, which some clients reject
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            // Conscrypt's raw RSA signing goes through Cipher RSA/ECB/NoPadding
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE, KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1)
            .setCertificateSubject(new X500Principal("CN=Miroir self-signed"))
            .setCertificateSerialNumber(BigInteger.ONE)
            .setCertificateNotBefore(notBefore.getTime())
            .setCertificateNotAfter(notAfter.getTime())
            .build());
        kpg.generateKeyPair();
    }

    private static SSLSocketFactory tls(KeyManager[] managers, String alias) throws GeneralSecurityException {
        // The default key manager may pick another alias in the store, so force this one
        for (int i = 0; i < managers.length; i++) {
            if (managers[i] instanceof X509ExtendedKeyManager) {
                managers[i] = new FixedAlias((X509ExtendedKeyManager) managers[i], alias);
            }
        }
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(managers, null, null);
        return ctx.getSocketFactory();
    }

    /** Always serves the given alias. */
    private static final class FixedAlias extends X509ExtendedKeyManager {
        private final X509ExtendedKeyManager delegate;
        private final String alias;

        FixedAlias(X509ExtendedKeyManager delegate, String alias) {
            this.delegate = delegate;
            this.alias = alias;
        }

        @Override public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) { return alias; }
        @Override public String chooseEngineServerAlias(String keyType, Principal[] issuers, SSLEngine engine) { return alias; }
        @Override public X509Certificate[] getCertificateChain(String a) { return delegate.getCertificateChain(a); }
        @Override public PrivateKey getPrivateKey(String a) { return delegate.getPrivateKey(a); }
        @Override public String[] getServerAliases(String keyType, Principal[] issuers) { return delegate.getServerAliases(keyType, issuers); }
        @Override public String chooseClientAlias(String[] keyTypes, Principal[] issuers, Socket socket) { return delegate.chooseClientAlias(keyTypes, issuers, socket); }
        @Override public String[] getClientAliases(String keyType, Principal[] issuers) { return delegate.getClientAliases(keyType, issuers); }
    }

    @Override public com.miroir.core.ImportedCertificate installCertificate(Context c, java.io.InputStream in, String password) throws IOException, GeneralSecurityException {
        return UserCertificate.install(c, in, password);
    }

    @Override public com.miroir.core.ImportedCertificate followCertificate(Context c, android.net.Uri uri, String password) throws IOException, GeneralSecurityException {
        return UserCertificate.follow(c, uri, password);
    }

    @Override public boolean refreshCertificate(Context c) { return UserCertificate.refresh(c); }
    @Override public String certificateProblem() { return UserCertificate.problem(); }
    @Override public String followedCertificate(Context c) { return UserCertificate.followedName(c); }
    @Override public void unfollowCertificate(Context c) { UserCertificate.unfollow(c); }
    @Override public void removeCertificate(Context c) { UserCertificate.remove(c); }
    @Override public com.miroir.core.ImportedCertificate certificate(Context c) { return UserCertificate.installedInfo(c); }
    @Override public long certificateChanged(Context c) { return UserCertificate.isInstalled(c) ? UserCertificate.file(c).lastModified() : 0; }
}
