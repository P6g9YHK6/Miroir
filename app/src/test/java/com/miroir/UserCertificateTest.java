package com.miroir;

import com.miroir.access.UserCertificate;

import android.content.Context;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Fixtures in src/test/resources/certs: CN=miroir.test, SAN miroir.test + 127.0.0.1,
 *  password "test-pass"; renewed.p12 is another one, for renewed.test; modern (OpenSSL 3+ default) and -legacy encodings, and one
 *  exported without its private key. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class UserCertificateTest {

    private final Context ctx = RuntimeEnvironment.getApplication();
    private MiroirService service;

    @After
    public void tearDown() throws Exception {
        if (service != null) {
            Method m = MiroirService.class.getDeclaredMethod("stopCapture");
            m.setAccessible(true);
            m.invoke(service);
        }
        MiroirService.setHttpsEnabled(false);
        staticFlag("httpsUserCert").set(false);
        UserCertificate.remove(ctx);
    }

    @Test
    public void importsModernAndLegacyFiles() throws Exception {
        for (String name : new String[]{"modern.p12", "legacy.p12"}) {
            com.miroir.core.ImportedCertificate info = UserCertificate.install(ctx, fixture(name), "test-pass");
            assertEquals(name, "miroir.test", info.subject);
            assertTrue(name, info.names.contains("miroir.test"));
            assertTrue(name, info.names.contains("127.0.0.1"));
            assertFalse(name, info.isExpired());
            assertTrue(UserCertificate.isInstalled(ctx));
            assertEquals("miroir.test", UserCertificate.installedInfo(ctx).subject);
        }
    }

    @Test
    public void wrongPasswordIsRejectedAndNothingIsInstalled() throws Exception {
        try {
            UserCertificate.install(ctx, fixture("modern.p12"), "nope");
            fail("expected a wrong password error");
        } catch (IOException e) {
            assertEquals("Wrong password for this certificate file", e.getMessage());
        }
        assertFalse(UserCertificate.isInstalled(ctx));
    }

    @Test
    public void fileWithoutPrivateKeyIsRejected() throws Exception {
        try {
            UserCertificate.install(ctx, fixture("no-key.p12"), "test-pass");
            fail("expected a missing key error");
        } catch (GeneralSecurityException e) {
            assertTrue(e.getMessage().contains("no private key"));
        }
        assertFalse(UserCertificate.isInstalled(ctx));
    }

    @Test
    public void removeForgetsCertificate() throws Exception {
        UserCertificate.install(ctx, fixture("modern.p12"), "test-pass");
        UserCertificate.remove(ctx);
        assertFalse(UserCertificate.isInstalled(ctx));
        assertNull(UserCertificate.installedInfo(ctx));
    }

    /** Another system renews the file: each good version is taken over, anything else changes nothing. */
    @Test
    public void followedFileIsKeptUpToDate() throws Exception {
        android.net.Uri uri = android.net.Uri.parse("content://files/cert.p12");
        String[] now = {"modern.p12"};
        org.robolectric.Shadows.shadowOf(ctx.getContentResolver()).registerInputStreamSupplier(uri, () -> {
            if (now[0] == null) throw new IllegalStateException("gone");
            return now[0].isEmpty() ? new java.io.ByteArrayInputStream(new byte[]{1, 2, 3}) : fixture(now[0]);
        });
        UserCertificate.follow(ctx, uri, "test-pass");
        assertEquals("cert.p12", UserCertificate.followedName(ctx));
        assertFalse("nothing new", UserCertificate.refresh(ctx));

        now[0] = "legacy.p12";
        long before = UserCertificate.file(ctx).length();
        assertTrue(UserCertificate.refresh(ctx));
        assertTrue(UserCertificate.file(ctx).length() != before);

        for (String bad : new String[]{"", "no-key.p12", null}) {
            now[0] = bad;
            assertFalse(UserCertificate.refresh(ctx));
            assertNotNull(UserCertificate.problem());
            assertEquals("the last good one stays", "miroir.test", UserCertificate.installedInfo(ctx).subject);
        }
        now[0] = "modern.p12";
        assertTrue(UserCertificate.refresh(ctx));
        assertNull(UserCertificate.problem());

        UserCertificate.remove(ctx);
        assertNull(UserCertificate.followedName(ctx));
        assertFalse(UserCertificate.refresh(ctx));
    }

    @Test
    public void httpsServerPresentsTheImportedCertificate() throws Exception {
        UserCertificate.install(ctx, fixture("modern.p12"), "test-pass");
        service = Robolectric.buildService(MiroirService.class).create().get();
        MiroirService.setHttpsEnabled(true);
        staticFlag("httpsUserCert").set(true);

        Method start = MiroirService.class.getDeclaredMethod("startHttpServer", int.class);
        start.setAccessible(true);
        start.invoke(service, 0);
        int port = awaitPort();

        assertEquals("CN=miroir.test", served(port));
    }

    /** The renewed certificate is served during the stream, on the same port. */
    @Test
    public void renewedCertificateIsServedWithoutARestart() throws Exception {
        android.net.Uri uri = android.net.Uri.parse("content://files/cert.p12");
        String[] now = {"modern.p12"};
        org.robolectric.Shadows.shadowOf(ctx.getContentResolver()).registerInputStreamSupplier(uri, () -> fixture(now[0]));
        UserCertificate.follow(ctx, uri, "test-pass");
        service = Robolectric.buildService(MiroirService.class).create().get();
        MiroirService.setHttpsEnabled(true);
        staticFlag("httpsUserCert").set(true);
        // A port of its own: 0 would give another one each time
        int port;
        try (ServerSocket free = new ServerSocket(0)) { port = free.getLocalPort(); }
        field("savedPort").set(service, port);
        field("running").set(service, true);
        Method start = MiroirService.class.getDeclaredMethod("startHttpServer", int.class);
        start.setAccessible(true);
        start.invoke(service, port);
        awaitPort();
        assertEquals("CN=miroir.test", served(port));

        now[0] = "renewed.p12";
        Method check = MiroirService.class.getDeclaredMethod("checkCertificate");
        check.setAccessible(true);
        check.invoke(service);
        String subject = null;
        for (long end = System.currentTimeMillis() + 10000; System.currentTimeMillis() < end; Thread.sleep(50)) {
            // The port is closed for a moment
            try { subject = served(port); } catch (IOException e) { continue; }
            if (subject.equals("CN=renewed.test")) break;
        }
        assertEquals("CN=renewed.test", subject);
    }

    private static String served(int port) throws Exception {
        SSLContext client = SSLContext.getInstance("TLS");
        client.init(null, new TrustManager[]{new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] c, String a) {}
            @Override public void checkServerTrusted(X509Certificate[] c, String a) {}
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, null);
        try (SSLSocket s = (SSLSocket) client.getSocketFactory().createSocket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            s.startHandshake();
            X509Certificate served = (X509Certificate) s.getSession().getPeerCertificates()[0];
            return served.getSubjectX500Principal().getName();
        }
    }

    private InputStream fixture(String name) {
        InputStream in = getClass().getClassLoader().getResourceAsStream("certs/" + name);
        assertNotNull("missing fixture " + name, in);
        return in;
    }

    private int awaitPort() throws Exception {
        Field f = field("serverSocket");
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            ServerSocket ss = (ServerSocket) f.get(service);
            if (ss != null && ss.getLocalPort() > 0) return ss.getLocalPort();
            Thread.sleep(10);
        }
        throw new AssertionError("HTTPS server did not start");
    }

    private static Field field(String name) throws Exception {
        Field f = MiroirService.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static AtomicBoolean staticFlag(String name) throws Exception {
        return (AtomicBoolean) field(name).get(null);
    }
}
