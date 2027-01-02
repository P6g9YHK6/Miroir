package com.miroir.core;

import android.util.Base64;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LoginTest {

    private static String basic(String creds) {
        return "Basic " + Base64.encodeToString(creds.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    private static String digest(String user, String password, String nonce) {
        String ha1 = Login.md5(user + ":" + Login.REALM + ":" + password), ha2 = Login.md5("DESCRIBE:/live");
        return "Digest username=\"" + user + "\", nonce=\"" + nonce + "\", uri=\"/live\", response=\""
            + Login.md5(ha1 + ":" + nonce + ":" + ha2) + "\"";
    }

    @Test
    public void emptyPinLetsNoOneIn() {
        Login l = new Login(null, "", true);
        assertFalse(l.usable());
        assertFalse(Login.credentialsOk(basic("any:"), "DESCRIBE", l, "n"));
        assertFalse(Login.credentialsOk(digest("any", "", "n"), "DESCRIBE", l, "n"));
        assertFalse(Login.credentialsOk(basic("any:"), "DESCRIBE", new Login(null, null, true), "n"));
    }

    @Test
    public void emptyNameAndPasswordLetNoOneIn() {
        Login l = new Login("", "", false);
        assertFalse(l.usable());
        assertFalse(Login.credentialsOk(basic(":"), "DESCRIBE", l, "n"));
        assertFalse(Login.credentialsOk(digest("", "", "n"), "DESCRIBE", l, "n"));
    }

    @Test
    public void setLoginsStillWork() {
        assertTrue(Login.credentialsOk(basic("x:2468"), "DESCRIBE", new Login(null, "2468", true), "n"));
        assertTrue(Login.credentialsOk(digest("cam", "secret", "n"), "DESCRIBE", new Login("cam", "secret", false), "n"));
        // A name without a password, as the viewer page allows
        assertTrue(Login.credentialsOk(basic("cam:"), "DESCRIBE", new Login("cam", "", false), "n"));
        assertFalse(Login.credentialsOk(basic("other:"), "DESCRIBE", new Login("cam", "", false), "n"));
    }
}
