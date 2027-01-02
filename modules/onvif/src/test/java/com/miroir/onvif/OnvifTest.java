package com.miroir.onvif;

import com.miroir.core.OnvifCamera;

import com.miroir.core.AuthLimiter;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OnvifTest {

    private com.miroir.core.Login login;
    private boolean rtsp = true;
    private boolean h264 = true;
    private final AuthLimiter limiter = new AuthLimiter(System::currentTimeMillis);

    private final OnvifCamera.Device device = new OnvifCamera.Device() {
        @Override public String scheme() { return "http"; }
        @Override public int httpPort() { return 8080; }
        @Override public boolean rtsp() { return rtsp; }
        @Override public boolean h264() { return h264; }
        @Override public int width() { return 1280; }
        @Override public int height() { return 720; }
        @Override public int fps() { return 30; }
        @Override public int quality() { return 70; }
        @Override public int bitrateKbps() { return 4000; }
        @Override public int h264Profile() { return 66; }
        @Override public com.miroir.core.Login login() { return login; }
        @Override public AuthLimiter limiter() { return limiter; }
        @Override public String deviceId() { return "6f1a2b3c-0000-4000-8000-000000000001"; }
        @Override public String model() { return "Google Pixel 7"; }
        @Override public String version() { return "3.1"; }
    };

    private static final String ENV = "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\">";

    private static String request(String security, String body) {
        return "<?xml version=\"1.0\"?>" + ENV + (security != null ? "<s:Header>" + security + "</s:Header>" : "")
            + "<s:Body>" + body + "</s:Body></s:Envelope>";
    }

    private static String media(String action) { return "<" + action + " xmlns=\"http://www.onvif.org/ver10/media/wsdl\"><ProfileToken>main</ProfileToken></" + action + ">"; }
    private static String dev(String action) { return "<" + action + " xmlns=\"http://www.onvif.org/ver10/device/wsdl\"/>"; }

    private OnvifCamera.Response ask(String body) { return Onvif.handle("/onvif/device_service", body, new HashMap<>(), "192.168.1.30:8080", "k", device, null); }

    @Test
    public void passwordDigestMatchesTheOnvifGuide() {
        assertEquals("tuOSpGlFlIXsozq4HFNeeGeFLEI=", Onvif.passwordDigest("LKqI6G/AikKCQrN0zqZFlg==", "2010-09-16T07:50:45Z", "userpassword"));
    }

    @Test
    public void readsTheActionAndTheToken() {
        String body = request("<Security xmlns=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd\">"
            + "<UsernameToken><Username>admin</Username>"
            + "<Password Type=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest\">abc</Password>"
            + "<Nonce>bm9uY2U=</Nonce><Created xmlns=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd\">2026-01-01T00:00:00Z</Created>"
            + "</UsernameToken></Security>", media("GetStreamUri"));
        Onvif.Request r = Onvif.parse(body);
        assertEquals("GetStreamUri", r.action);
        assertEquals("http://www.onvif.org/ver10/media/wsdl", r.namespace);
        assertEquals("admin", r.user);
        assertEquals("abc", r.password);
        assertEquals("bm9uY2U=", r.nonce);
        assertEquals("2026-01-01T00:00:00Z", r.created);
        assertTrue(r.passwordType.endsWith("#PasswordDigest"));
    }

    @Test
    public void streamUriIsRtspWhenItsOn() {
        OnvifCamera.Response r = ask(request(null, media("GetStreamUri")));
        assertEquals(200, r.status);
        assertTrue(r.body, r.body.contains("<tt:Uri>rtsp://192.168.1.30:8080/live</tt:Uri>"));
        rtsp = false;
        h264 = false;
        assertTrue(ask(request(null, media("GetStreamUri"))).body.contains("<tt:Uri>http://192.168.1.30:8080/stream</tt:Uri>"));
        assertTrue(ask(request(null, media("GetSnapshotUri"))).body.contains("<tt:Uri>http://192.168.1.30:8080/snapshot.jpg</tt:Uri>"));
    }

    @Test
    public void profileDescribesTheEncoder() {
        String body = ask(request(null, media("GetProfiles"))).body;
        assertTrue(body.contains("<trt:Profiles token=\"main\""));
        assertTrue(body.contains("<tt:Encoding>H264</tt:Encoding>"));
        assertTrue(body.contains("<tt:Width>1280</tt:Width>"));
        assertTrue(body.contains("<tt:H264Profile>Baseline</tt:H264Profile>"));
        assertTrue(body.contains("<tt:GovLength>60</tt:GovLength>"));
    }

    @Test
    public void deviceServiceAnswersWhatClientsAskFirst() {
        String caps = ask(request(null, dev("GetCapabilities"))).body;
        assertTrue(caps.contains("<tt:XAddr>http://192.168.1.30:8080/onvif/media_service</tt:XAddr>"));
        assertTrue(ask(request(null, dev("GetSystemDateAndTime"))).body.contains("<tt:UTCDateTime>"));
        String info = ask(request(null, dev("GetDeviceInformation"))).body;
        assertTrue(info.contains("<tds:Model>Google Pixel 7</tds:Model>"));
        String scopes = ask(request(null, dev("GetScopes"))).body;
        assertTrue(scopes.contains("onvif://www.onvif.org/hardware/Google_Pixel_7"));
    }

    @Test
    public void unknownActionIsAFault() {
        OnvifCamera.Response r = ask(request(null, "<ContinuousMove xmlns=\"http://www.onvif.org/ver20/ptz/wsdl\"/>"));
        assertEquals(500, r.status);
        assertTrue(r.body.contains("ter:ActionNotSupported"));
        assertEquals(400, ask("not xml").status);
    }

    @Test
    public void aLoginIsNeededExceptForTheClock() {
        login = new com.miroir.core.Login(null, "2468", true);
        assertEquals(200, ask(request(null, dev("GetSystemDateAndTime"))).status);
        OnvifCamera.Response refused = ask(request(null, media("GetStreamUri")));
        assertEquals(400, refused.status);
        assertTrue(refused.body.contains("ter:NotAuthorized"));

        String created = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT) {{
            setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        }}.format(new java.util.Date());
        String nonce = "LKqI6G/AikKCQrN0zqZFlg==";
        String token = "<Security xmlns=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd\"><UsernameToken>"
            + "<Username>admin</Username><Password Type=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest\">"
            + Onvif.passwordDigest(nonce, created, "2468") + "</Password><Nonce>" + nonce + "</Nonce><Created>" + created + "</Created></UsernameToken></Security>";
        assertEquals(200, ask(request(token, media("GetStreamUri"))).status);

        String text = "<Security><UsernameToken><Username>x</Username><Password>2468</Password></UsernameToken></Security>";
        assertEquals(200, ask(request(text, media("GetProfiles"))).status);
        String wrong = "<Security><UsernameToken><Username>x</Username><Password>1111</Password></UsernameToken></Security>";
        assertEquals(400, ask(request(wrong, media("GetProfiles"))).status);

        Map<String, String> basic = new HashMap<>();
        basic.put("authorization", "Basic " + android.util.Base64.encodeToString("nvr:2468".getBytes(), android.util.Base64.NO_WRAP));
        assertEquals(200, Onvif.handle("/onvif/media_service", request(null, media("GetProfiles")), basic, "h", "k2", device, null).status);
    }

    @Test
    public void oldTokensAreRefused() {
        com.miroir.core.Login l = new com.miroir.core.Login(null, "userpassword", true);
        Onvif.Request r = new Onvif.Request();
        r.user = "admin";
        r.passwordType = "...#PasswordDigest";
        r.nonce = "LKqI6G/AikKCQrN0zqZFlg==";
        r.created = "2010-09-16T07:50:45Z";
        r.password = "tuOSpGlFlIXsozq4HFNeeGeFLEI=";
        Long then = Onvif.parseTime(r.created);
        assertNotNull(then);
        assertTrue(Onvif.tokenOk(r, l, then + 1000));
        assertFalse(Onvif.tokenOk(r, l, then + 3_600_000));
        assertNotNull(Onvif.parseTime("2026-03-01T10:00:00.123456+01:00"));
    }

    @Test
    public void emptyPinRefusesEveryToken() {
        com.miroir.core.Login empty = new com.miroir.core.Login(null, "", true);
        Onvif.Request r = new Onvif.Request();
        r.user = "admin";
        r.password = "";
        assertFalse(Onvif.tokenOk(r, empty, 0));
        r.passwordType = "...#PasswordDigest";
        r.nonce = "LKqI6G/AikKCQrN0zqZFlg==";
        r.created = "2010-09-16T07:50:45Z";
        r.password = Onvif.passwordDigest(r.nonce, r.created, "");
        long then = Onvif.parseTime(r.created);
        assertFalse(Onvif.tokenOk(r, empty, then));
        // A name without a password: checked, not a crash
        com.miroir.core.Login named = new com.miroir.core.Login("admin", null, false);
        assertTrue(Onvif.tokenOk(r, named, then));
    }

    @Test
    public void hostsAndMacs() {
        assertEquals("192.168.1.30", Onvif.hostPart("192.168.1.30:8080"));
        assertEquals("[fe80::1]", Onvif.hostPart("[fe80::1]:8080"));
        assertEquals("miroir.local", Onvif.hostPart("miroir.local"));
        String mac = Onvif.pseudoMac("x");
        assertTrue(mac.matches("([0-9a-f]{2}:){5}[0-9a-f]{2}"));
        assertEquals("locally administered, unicast", 2, Integer.parseInt(mac.substring(0, 2), 16) & 3);
        assertEquals(mac, Onvif.pseudoMac("x"));
    }
}
