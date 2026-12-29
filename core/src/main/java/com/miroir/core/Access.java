package com.miroir.core;

import android.content.Context;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Map;

import javax.net.ssl.SSLSocketFactory;

/**
 * Who may watch: the targets that declare it ({@link Target#throughAccess}) ask it first. It checks
 * the PIN or login, locks out whoever keeps guessing, and serves HTTPS where the build has it.
 */
public interface Access extends Module {
    /** What else it does, on the map: "lockout, HTTPS". */
    String note();

    /** What a request gets. */
    enum Verdict {
        /** In. */
        LET,
        /** The page asking for the PIN. */
        LOGIN_PAGE,
        /** Too many wrong tries from there: 429. */
        BLOCKED,
        /** A tool that sends its login only when asked: 401 with a Basic challenge. */
        ASK_LOGIN,
        /** 401 with a challenge for a login, 403 for a PIN. */
        REFUSE
    }

    final class Answer {
        public final Verdict verdict;
        /** It came with a PIN or login, and a wrong one. */
        public final boolean wrong;
        /** How long that address is still locked out. */
        public final long blockedMs;

        public Answer(Verdict verdict, boolean wrong, long blockedMs) {
            this.verdict = verdict;
            this.wrong = wrong;
            this.blockedMs = blockedMs;
        }
    }

    /**
     * A request from {@code client} ({@link AuthLimiter#keyFor}) for {@code path}: {@code login}
     * null when anyone may watch; {@code page} for the viewer's pages, not its streams.
     */
    Answer check(Login login, String client, boolean page, String path, String query, Map<String, String> headers);

    /** The request came with the PIN or the login. */
    boolean authorized(Login login, String query, Map<String, String> headers);

    /** The lockout every login shares: the viewer page, RTSP, ONVIF and the remote control. */
    AuthLimiter limiter();

    /** This build serves HTTPS. */
    boolean https();

    /** TLS with the phone's own key, made the first time; {@code fresh} throws a broken one away first. */
    SSLSocketFactory selfSigned(boolean fresh) throws GeneralSecurityException, IOException;

    /** TLS with the certificate the user imported. */
    SSLSocketFactory imported(Context c) throws GeneralSecurityException, IOException;

    // ---- The certificate the user imported: none where the build has no HTTPS ----

    /** Imports one from a PKCS#12 file, in place of any before. */
    default ImportedCertificate installCertificate(Context c, java.io.InputStream in, String password) throws IOException, GeneralSecurityException {
        throw new IOException("No HTTPS in this build");
    }

    /** Imports one from a file the phone keeps up to date (a renewing certificate), and follows it. */
    default ImportedCertificate followCertificate(Context c, android.net.Uri uri, String password) throws IOException, GeneralSecurityException {
        throw new IOException("No HTTPS in this build");
    }

    /** Takes the followed file again when it changed; true when it did. */
    default boolean refreshCertificate(Context c) { return false; }

    /** Why the followed file couldn't be read last time, or null. */
    default String certificateProblem() { return null; }

    /** The followed file's name, or null when none is followed. */
    default String followedCertificate(Context c) { return null; }

    default void unfollowCertificate(Context c) {}

    default void removeCertificate(Context c) {}

    /** The one imported, or null. */
    default ImportedCertificate certificate(Context c) { return null; }

    /** When the one imported last changed, 0 for none. */
    default long certificateChanged(Context c) { return 0; }
}
