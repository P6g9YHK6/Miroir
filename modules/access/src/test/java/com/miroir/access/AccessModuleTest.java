package com.miroir.access;

import android.util.Base64;

import com.miroir.core.Access;
import com.miroir.core.AuthLimiter;
import com.miroir.core.Login;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AccessModuleTest {
    private final AccessModule access = new AccessModule();
    private static final Login PIN = new Login(null, "123456", true), LOGIN = new Login("viewer", "s3cret", false);
    private static final Map<String, String> NONE = Collections.emptyMap();

    private static Map<String, String> basic(String user, String pass) {
        Map<String, String> h = new HashMap<>();
        h.put("authorization", "Basic " + Base64.encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        return h;
    }

    @Test
    public void openLetsEveryoneIn() {
        assertEquals(Access.Verdict.LET, access.check(null, "a", true, "/", null, NONE).verdict);
    }

    @Test
    public void thePinGoesInTheAddressOrAsAnyNamesPassword() {
        assertTrue(access.authorized(PIN, "pin=123456", NONE));
        assertTrue(access.authorized(PIN, null, basic("nvr", "123456")));
        assertFalse(access.authorized(PIN, "pin=000000", NONE));
        assertFalse(access.authorized(new Login(null, "", true), "pin=", NONE));
    }

    @Test
    public void aLoginNeedsBothNameAndPassword() {
        assertTrue(access.authorized(LOGIN, null, basic("viewer", "s3cret")));
        assertFalse(access.authorized(LOGIN, null, basic("other", "s3cret")));
        assertFalse(access.authorized(LOGIN, "pin=s3cret", NONE));
    }

    @Test
    public void aPagesVisitorGetsThePinPageAToolAChallenge() {
        assertEquals(Access.Verdict.LOGIN_PAGE, access.check(PIN, "a", true, "/", null, NONE).verdict);
        assertEquals(Access.Verdict.ASK_LOGIN, access.check(PIN, "a", false, "/snapshot.jpg", null, NONE).verdict);
        assertEquals(Access.Verdict.REFUSE, access.check(LOGIN, "a", false, "/stream", null, NONE).verdict);
        assertTrue(access.check(PIN, "a", true, "/", "pin=1", NONE).wrong);
    }

    @Test
    public void whoeverKeepsGuessingIsLockedOutThenAServiceStartsAfresh() {
        for (int i = 0; i < AuthLimiter.MAX_WRONG; i++) access.check(PIN, "a", false, "/stream", "pin=" + i, NONE);
        Access.Answer a = access.check(PIN, "a", false, "/stream", "pin=123456", NONE);
        assertEquals(Access.Verdict.BLOCKED, a.verdict);
        assertTrue(a.blockedMs > 0);
        // Another address isn't
        assertEquals(Access.Verdict.LET, access.check(PIN, "b", false, "/stream", "pin=123456", NONE).verdict);
        access.attach(null);
        assertEquals(Access.Verdict.LET, access.check(PIN, "a", false, "/stream", "pin=123456", NONE).verdict);
    }

    @Test
    public void lightSaysItHasNoHttps() {
        assertEquals("lockout, HTTPS", access.note());
        com.miroir.core.AppInfo.light = true;
        try {
            assertEquals("lockout", access.note());
            assertFalse(access.https());
        } finally {
            com.miroir.core.AppInfo.light = false;
        }
    }
}
