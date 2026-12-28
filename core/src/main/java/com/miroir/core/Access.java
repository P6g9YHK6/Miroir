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
}
