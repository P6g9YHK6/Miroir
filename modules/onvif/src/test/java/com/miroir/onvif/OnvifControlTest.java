package com.miroir.onvif;

import com.miroir.core.OnvifCamera;

import com.miroir.core.AuthLimiter;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** What an NVR can do with the phone over ONVIF: flashlight, focus, zoom, restart, motion. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OnvifControlTest {

    private com.miroir.core.Login login;
    private final AuthLimiter limiter = new AuthLimiter(System::currentTimeMillis);
    /** Posts to push consumers, kept here instead of sent; {@code consumerUp} is whether they take them. */
    private final java.util.List<String[]> posted = new java.util.ArrayList<>();
    private boolean consumerUp = true;
    private final OnvifEvents events = new OnvifEvents((url, body) -> {
        posted.add(new String[] {url, body});
        return consumerUp;
    }, Runnable::run);
    private boolean control = true, motion = true, camera = true, torch, autoFocus = true;
    private int syncs;
    private float zoom, zoomSpeed;
    private long zoomFor;
    private int restarts, stops;
    private Boolean paused;

    private final OnvifCamera.Device device = new OnvifCamera.Device() {
        @Override public String scheme() { return "http"; }
        @Override public int httpPort() { return 8080; }
        @Override public boolean rtsp() { return true; }
        @Override public boolean h264() { return true; }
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
        @Override public boolean nvrControl() { return control; }
        @Override public boolean motionDetection() { return motion; }
        @Override public void restart() { restarts++; }
        @Override public void clockSynced() { syncs++; }
        @Override public void setPaused(boolean on) { paused = on; }
        @Override public boolean cameraOn() { return camera; }
        @Override public boolean torch() { return torch; }
        @Override public boolean setTorch(boolean on) { torch = on; return true; }
        @Override public boolean autoFocus() { return autoFocus; }
        @Override public void setAutoFocus(boolean on) { autoFocus = on; }
        @Override public float zoom() { return zoom; }
        @Override public void setZoom(float z) { zoom = z; }
        @Override public void zoomMove(float speed, long ms) { zoomSpeed = speed; zoomFor = ms; }
        @Override public void zoomStop() { stops++; }
    };

    private static final String IMG = "http://www.onvif.org/ver20/imaging/wsdl", PTZ = "http://www.onvif.org/ver20/ptz/wsdl",
        DEV = "http://www.onvif.org/ver10/device/wsdl", EV = "http://www.onvif.org/ver10/events/wsdl",
        WSNT = "http://docs.oasis-open.org/wsn/b-2", TT = "http://www.onvif.org/ver10/schema";

    private OnvifCamera.Response ask(String path, String inner) {
        String body = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\" xmlns:tt=\"" + TT + "\">"
            + "<s:Body>" + inner + "</s:Body></s:Envelope>";
        return Onvif.handle(path, body, new HashMap<>(), "192.168.1.30:8080", "k", device, events);
    }

    private OnvifCamera.Response imaging(String settings) {
        return ask("/onvif/imaging_service", "<SetImagingSettings xmlns=\"" + IMG + "\"><VideoSourceToken>screen</VideoSourceToken>"
            + "<ImagingSettings>" + settings + "</ImagingSettings></SetImagingSettings>");
    }

    private OnvifCamera.Response ptz(String inner) { return ask("/onvif/ptz_service", inner); }

    @Test
    public void capabilitiesOfferOnlyWhatIsOn() {
        String all = ask("/onvif/device_service", "<GetCapabilities xmlns=\"" + DEV + "\"/>").body;
        assertTrue(all.contains("/onvif/imaging_service"));
        assertTrue(all.contains("/onvif/ptz_service"));
        assertTrue(all.contains("/onvif/events_service"));
        assertTrue(all.contains("<tt:WSPullPointSupport>true"));
        // The order the schema asks for: Events, Imaging, Media, PTZ
        assertTrue(all.indexOf("<tt:Events>") < all.indexOf("<tt:Imaging>"));
        assertTrue(all.indexOf("<tt:Imaging>") < all.indexOf("<tt:Media>"));
        assertTrue(all.indexOf("<tt:Media>") < all.indexOf("<tt:PTZ>"));

        control = false;
        motion = false;
        String none = ask("/onvif/device_service", "<GetCapabilities xmlns=\"" + DEV + "\"/>").body;
        assertFalse(none.contains("imaging_service"));
        assertFalse(none.contains("ptz_service"));
        assertFalse(none.contains("events_service"));
        assertFalse(ask("/onvif/media_service", "<GetProfiles xmlns=\"http://www.onvif.org/ver10/media/wsdl\"/>").body.contains("PTZConfiguration"));
        assertEquals(500, imaging("<tt:IrCutFilter>OFF</tt:IrCutFilter>").status);
        assertFalse(torch);
    }

    @Test
    public void theProfileHasZoomWithPanTiltSpaces() {
        String p = ask("/onvif/media_service", "<GetProfiles xmlns=\"http://www.onvif.org/ver10/media/wsdl\"/>").body;
        assertTrue(p.contains("<tt:PTZConfiguration token=\"ptz\">"));
        assertTrue(p.contains("DefaultContinuousPanTiltVelocitySpace"));
        assertTrue(p.contains("DefaultRelativePanTiltTranslationSpace"));
        assertTrue(p.contains("DefaultAbsolutePantTiltPositionSpace"));
        assertTrue(p.indexOf("VideoEncoderConfiguration") < p.indexOf("PTZConfiguration"));
    }

    @Test
    public void irLampIsTheFlashlightAndFocusFollows() {
        assertEquals(200, imaging("<tt:IrCutFilter>OFF</tt:IrCutFilter>").status);
        assertTrue(torch);
        imaging("<tt:IrCutFilter>ON</tt:IrCutFilter>");
        assertFalse(torch);
        imaging("<tt:Focus><tt:AutoFocusMode>MANUAL</tt:AutoFocusMode></tt:Focus>");
        assertFalse(autoFocus);
        imaging("<tt:Focus><tt:AutoFocusMode>AUTO</tt:AutoFocusMode></tt:Focus>");
        assertTrue(autoFocus);
        torch = true;
        String now = ask("/onvif/imaging_service", "<GetImagingSettings xmlns=\"" + IMG + "\"><VideoSourceToken>screen</VideoSourceToken></GetImagingSettings>").body;
        assertTrue(now.contains("<tt:IrCutFilter>OFF</tt:IrCutFilter>"));
        assertTrue(now.contains("<tt:AutoFocusMode>AUTO</tt:AutoFocusMode>"));
    }

    @Test
    public void withoutACameraTheFlashlightAndZoomSaySo() {
        camera = false;
        OnvifCamera.Response r = imaging("<tt:IrCutFilter>OFF</tt:IrCutFilter>");
        assertEquals(500, r.status);
        assertTrue(r.body.contains("No camera"));
        assertEquals(500, ptz("<RelativeMove xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken>"
            + "<Translation><tt:Zoom x=\"0.1\"/></Translation></RelativeMove>").status);
        assertFalse(torch);
    }

    @Test
    public void zoomMovesAreAppliedAndKeptInRange() {
        assertEquals(200, ptz("<AbsoluteMove xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken>"
            + "<Position><tt:PanTilt x=\"0.3\" y=\"0\"/><tt:Zoom x=\"0.5\"/></Position></AbsoluteMove>").status);
        assertEquals(.5f, zoom, 1e-6);
        ptz("<RelativeMove xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken>"
            + "<Translation><tt:PanTilt x=\"0\" y=\"0\"/><tt:Zoom x=\"0.1\"/></Translation></RelativeMove>");
        assertEquals(.6f, zoom, 1e-6);
        ptz("<RelativeMove xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken><Translation><tt:Zoom x=\"2\"/></Translation></RelativeMove>");
        assertEquals(1f, zoom, 1e-6);
        ptz("<AbsoluteMove xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken><Position><tt:Zoom x=\"-0.4\"/></Position></AbsoluteMove>");
        assertEquals(0f, zoom, 1e-6);
        // Pan alone: taken and left alone
        assertEquals(200, ptz("<RelativeMove xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken>"
            + "<Translation><tt:PanTilt x=\"0.1\" y=\"0\"/></Translation></RelativeMove>").status);
        assertEquals(0f, zoom, 1e-6);
    }

    @Test
    public void continuousZoomStopsByItself() {
        ptz("<ContinuousMove xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken><Velocity><tt:Zoom x=\"-0.5\"/></Velocity></ContinuousMove>");
        assertEquals(-.5f, zoomSpeed, 1e-6);
        assertEquals(Onvif.ZOOM_RUN_MS, zoomFor);
        ptz("<ContinuousMove xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken><Velocity><tt:Zoom x=\"1\"/></Velocity>"
            + "<Timeout>PT0.3S</Timeout></ContinuousMove>");
        assertEquals(300, zoomFor);
        // Home Assistant's stop names pan and tilt only: zoom stops all the same
        ptz("<Stop xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken><PanTilt>true</PanTilt><Zoom>false</Zoom></Stop>");
        assertEquals(1, stops);
    }

    @Test
    public void theWiperPausesTheStream() {
        OnvifCamera.Response r = ptz("<SendAuxiliaryCommand xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken>"
            + "<AuxiliaryData>tt:Wiper|Off</AuxiliaryData></SendAuxiliaryCommand>");
        assertEquals(200, r.status);
        assertTrue(r.body.contains("<tptz:AuxiliaryResponse>tt:Wiper|Off</tptz:AuxiliaryResponse>"));
        assertEquals(Boolean.FALSE, paused);
        assertEquals(200, ptz("<SendAuxiliaryCommand xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken>"
            + "<AuxiliaryData>tt:Wiper|On</AuxiliaryData></SendAuxiliaryCommand>").status);
        assertEquals(Boolean.TRUE, paused);
        // Other commands still aren't
        r = ptz("<SendAuxiliaryCommand xmlns=\"" + PTZ + "\"><ProfileToken>main</ProfileToken>"
            + "<AuxiliaryData>tt:IRLamp|On</AuxiliaryData></SendAuxiliaryCommand>");
        assertEquals(500, r.status);
        assertTrue(r.body.contains("ActionNotSupported"));
    }

    @Test
    public void rebootRestartsTheStreamAndSettingTheClockIsOnlyNoted() {
        assertEquals(200, ask("/onvif/device_service", "<SystemReboot xmlns=\"" + DEV + "\"/>").status);
        assertEquals(1, restarts);
        String set = "<SetSystemDateAndTime xmlns=\"" + DEV + "\"><DateTimeType>Manual</DateTimeType><DaylightSavings>false</DaylightSavings></SetSystemDateAndTime>";
        // The clock stays the phone's: an NVR syncing it hears it's done, even without control
        assertEquals(200, ask("/onvif/device_service", set).status);
        control = false;
        assertEquals(200, ask("/onvif/device_service", set).status);
        assertEquals(1, restarts);
        assertEquals(2, syncs);
        // The clock stays the phone's own, synced by the network
        assertTrue(ask("/onvif/device_service", "<GetSystemDateAndTime xmlns=\"" + DEV + "\"/>").body.contains("<tt:DateTimeType>NTP"));
    }

    @Test
    public void controlsNeedTheLogin() {
        login = new com.miroir.core.Login(null, "123456", true);
        assertEquals(400, imaging("<tt:IrCutFilter>OFF</tt:IrCutFilter>").status);
        assertEquals(400, ask("/onvif/device_service", "<SystemReboot xmlns=\"" + DEV + "\"/>").status);
        assertFalse(torch);
        assertEquals(0, restarts);
    }

    // ---- Events ----

    private String subscribe() {
        OnvifCamera.Response r = ask("/onvif/events_service", "<CreatePullPointSubscription xmlns=\"" + EV + "\">"
            + "<InitialTerminationTime>PT10M</InitialTerminationTime></CreatePullPointSubscription>");
        assertEquals(200, r.status);
        Matcher m = Pattern.compile("<wsa:Address>http://192\\.168\\.1\\.30:8080(/onvif/events/[0-9a-f]+)</wsa:Address>").matcher(r.body);
        assertTrue(r.body, m.find());
        return m.group(1);
    }

    private OnvifCamera.Response pull(String at, String timeout) {
        return ask(at, "<PullMessages xmlns=\"" + EV + "\"><Timeout>" + timeout + "</Timeout><MessageLimit>10</MessageLimit></PullMessages>");
    }

    @Test
    public void aSubscriptionStartsWithTheStateAndHearsChanges() {
        String at = subscribe();
        String first = pull(at, "PT1S").body;
        assertTrue(first.contains(OnvifEvents.TOPIC));
        assertTrue(first.contains("PropertyOperation=\"Initialized\""));
        assertTrue(first.contains("Name=\"IsMotion\" Value=\"false\""));
        assertTrue(first.contains("Name=\"VideoSourceConfigurationToken\""));
        assertTrue(first.contains("<wsa:Action>http://www.onvif.org/ver10/events/wsdl/PullPointSubscription/PullMessagesResponse</wsa:Action>"));

        events.motion(true, System.currentTimeMillis());
        String change = pull(at, "PT1S").body;
        assertTrue(change.contains("PropertyOperation=\"Changed\""));
        assertTrue(change.contains("Name=\"IsMotion\" Value=\"true\""));
    }

    @Test
    public void aPullWithNoNewsWaitsThenComesBackEmpty() {
        String at = subscribe();
        pull(at, "PT1S");
        long start = System.currentTimeMillis();
        OnvifCamera.Response r = pull(at, "PT0.5S");
        assertTrue(System.currentTimeMillis() - start >= 400);
        assertEquals(200, r.status);
        assertFalse(r.body.contains("NotificationMessage"));
    }

    @Test
    public void aPullWakesUpWhenMotionStarts() throws Exception {
        String at = subscribe();
        pull(at, "PT1S");
        Thread mover = new Thread(() -> {
            try { Thread.sleep(200); } catch (InterruptedException ignored) {}
            events.motion(true, System.currentTimeMillis());
        });
        mover.start();
        long start = System.currentTimeMillis();
        String body = pull(at, "PT30S").body;
        assertTrue(System.currentTimeMillis() - start < 5_000);
        assertTrue(body.contains("Value=\"true\""));
        mover.join();
    }

    @Test
    public void renewUnsubscribeAndSynchronize() {
        String at = subscribe();
        pull(at, "PT1S");
        assertEquals(200, ask(at, "<Renew xmlns=\"" + WSNT + "\"><TerminationTime>PT20M</TerminationTime></Renew>").status);
        assertEquals(200, ask(at, "<SetSynchronizationPoint xmlns=\"" + EV + "\"/>").status);
        assertTrue(pull(at, "PT1S").body.contains("PropertyOperation=\"Initialized\""));
        assertEquals(200, ask(at, "<Unsubscribe xmlns=\"" + WSNT + "\"/>").status);
        assertEquals(400, pull(at, "PT1S").status);
        assertEquals(0, events.count());
    }

    @Test
    public void bothMotionTopicsGoOut() {
        String at = subscribe();
        String first = pull(at, "PT1S").body;
        assertTrue(first.contains(OnvifEvents.ALARM));
        assertTrue(first.contains("Name=\"Source\" Value=\"screen\""));
        assertTrue(first.contains("Name=\"State\" Value=\"false\""));
        events.motion(true, System.currentTimeMillis());
        String on = pull(at, "PT1S").body;
        assertTrue(on.contains("Name=\"State\" Value=\"true\""));
        assertTrue(on.contains("Name=\"IsMotion\" Value=\"true\""));
        events.motion(false, System.currentTimeMillis());
        assertTrue(pull(at, "PT1S").body.contains("Name=\"State\" Value=\"false\""));
    }

    @Test
    public void aTopicFilterPicksTheTopics() {
        OnvifCamera.Response r = ask("/onvif/events_service", "<CreatePullPointSubscription xmlns=\"" + EV + "\">"
            + "<Filter><TopicExpression xmlns=\"" + WSNT + "\" Dialect=\"http://www.onvif.org/ver10/tev/topicExpression/ConcreteSet\""
            + " xmlns:t=\"http://www.onvif.org/ver10/topics\">t:VideoSource//.</TopicExpression></Filter></CreatePullPointSubscription>");
        assertEquals(200, r.status);
        Matcher m = Pattern.compile("(/onvif/events/[0-9a-f]+)<").matcher(r.body);
        assertTrue(m.find());
        String first = pull(m.group(1), "PT1S").body;
        assertTrue(first.contains(OnvifEvents.ALARM));
        assertFalse(first.contains(OnvifEvents.TOPIC));

        assertEquals(OnvifEvents.ALL, OnvifEvents.topics(null));
        assertEquals(OnvifEvents.ALL, OnvifEvents.topics("tns1:RuleEngine/CellMotionDetector/Motion|tns1:VideoSource/MotionAlarm"));
        assertEquals(1, OnvifEvents.topics("tns1:RuleEngine//."));
        assertEquals(0, OnvifEvents.topics("tns1:Device/Trigger/DigitalInput"));
        assertEquals(400, ask("/onvif/events_service", "<CreatePullPointSubscription xmlns=\"" + EV + "\"><Filter>"
            + "<TopicExpression xmlns=\"" + WSNT + "\">tns1:Device/Trigger</TopicExpression></Filter></CreatePullPointSubscription>").status);
    }

    @Test
    public void aPullKeepsTheSubscriptionAlive() throws Exception {
        // A second to live, then a pull that may wait three: its state is queued, so it answers at once
        String id = events.subscribe(1000, OnvifEvents.ALL, System.currentTimeMillis());
        long before = System.currentTimeMillis();
        assertNotNull(events.pull(id, 3000, 10));
        // At least its wait after it answered, so past the wait from before it started, however slow
        assertTrue(events.expiresMs(id) >= before + 3000);
    }

    // ---- Push: WS-BaseNotification Subscribe ----

    private String pushSubscribe(String consumer) {
        OnvifCamera.Response r = ask("/onvif/events_service", "<Subscribe xmlns=\"" + WSNT + "\"><ConsumerReference>"
            + "<Address xmlns=\"http://www.w3.org/2005/08/addressing\">" + consumer + "</Address></ConsumerReference>"
            + "<InitialTerminationTime>PT10M</InitialTerminationTime></Subscribe>");
        assertEquals(r.body, 200, r.status);
        assertTrue(r.body.contains("<wsnt:CurrentTime>"));
        assertTrue(r.body.contains("<wsnt:TerminationTime>"));
        Matcher m = Pattern.compile("<wsnt:SubscriptionReference><wsa:Address>http://192\\.168\\.1\\.30:8080(/onvif/events/[0-9a-f]+)</wsa:Address>").matcher(r.body);
        assertTrue(r.body, m.find());
        return m.group(1);
    }

    @Test
    public void aPushSubscriptionIsPostedTheStateThenChanges() {
        String at = pushSubscribe("http://192.168.1.40:8123/api/webhook/onvif");
        assertEquals(1, posted.size());
        assertEquals("http://192.168.1.40:8123/api/webhook/onvif", posted.get(0)[0]);
        String first = posted.get(0)[1];
        assertTrue(first.contains("<wsa:Action>http://docs.oasis-open.org/wsn/bw-2/NotificationConsumer/Notify</wsa:Action>"));
        assertTrue(first.contains("<wsnt:Notify>"));
        assertTrue(first.contains("PropertyOperation=\"Initialized\""));
        assertTrue(first.contains(OnvifEvents.TOPIC));
        assertTrue(first.contains(OnvifEvents.ALARM));
        assertTrue(first.contains("<wsnt:SubscriptionReference><wsa:Address>http://192.168.1.30:8080" + at + "</wsa:Address>"));

        events.motion(true, System.currentTimeMillis());
        assertEquals(2, posted.size());
        assertTrue(posted.get(1)[1].contains("PropertyOperation=\"Changed\""));
        assertTrue(posted.get(1)[1].contains("Name=\"IsMotion\" Value=\"true\""));

        // The same manager address renews, synchronizes and ends it; pulls are for pull points
        assertEquals(200, ask(at, "<Renew xmlns=\"" + WSNT + "\"><TerminationTime>PT20M</TerminationTime></Renew>").status);
        assertEquals(200, ask(at, "<SetSynchronizationPoint xmlns=\"" + EV + "\"/>").status);
        assertEquals(3, posted.size());
        assertTrue(posted.get(2)[1].contains("PropertyOperation=\"Initialized\""));
        assertEquals(400, pull(at, "PT1S").status);
        assertEquals(200, ask(at, "<Unsubscribe xmlns=\"" + WSNT + "\"/>").status);
        events.motion(false, System.currentTimeMillis());
        assertEquals(3, posted.size());
    }

    @Test
    public void aConsumerThatKeepsFailingIsDropped() {
        consumerUp = false;
        pushSubscribe("http://192.168.1.40/hook");
        for (int i = 1; i < OnvifEvents.MAX_FAILURES; i++) events.motion(i % 2 == 1, System.currentTimeMillis());
        assertEquals(0, events.count());
        int sent = posted.size();
        events.motion(!events.motion(), System.currentTimeMillis());
        assertEquals(sent, posted.size());
    }

    @Test
    public void pushNeedsAnHttpConsumerAndTheLogin() {
        assertEquals(400, ask("/onvif/events_service", "<Subscribe xmlns=\"" + WSNT + "\"><ConsumerReference>"
            + "<Address xmlns=\"http://www.w3.org/2005/08/addressing\">file:///etc/passwd</Address></ConsumerReference></Subscribe>").status);
        assertEquals(400, ask("/onvif/events_service", "<Subscribe xmlns=\"" + WSNT + "\"/>").status);
        login = new com.miroir.core.Login(null, "123456", true);
        assertEquals(400, ask("/onvif/events_service", "<Subscribe xmlns=\"" + WSNT + "\"><ConsumerReference>"
            + "<Address xmlns=\"http://www.w3.org/2005/08/addressing\">http://192.168.1.40/hook</Address></ConsumerReference></Subscribe>").status);
        assertEquals(0, events.count());
        assertTrue(posted.isEmpty());
        String caps = ask("/onvif/events_service", "<GetServiceCapabilities xmlns=\"" + EV + "\"/>").body;
        assertTrue(caps.contains("MaxNotificationProducers=\"" + OnvifEvents.MAX_SUBSCRIPTIONS + "\""));
    }

    @Test
    public void subscriptionsShareOneCap() {
        for (int i = 0; i < OnvifEvents.MAX_SUBSCRIPTIONS / 2; i++) subscribe();
        for (int i = 0; i < OnvifEvents.MAX_SUBSCRIPTIONS / 2; i++) pushSubscribe("http://192.168.1.40/hook");
        assertEquals(500, ask("/onvif/events_service", "<Subscribe xmlns=\"" + WSNT + "\"><ConsumerReference>"
            + "<Address xmlns=\"http://www.w3.org/2005/08/addressing\">http://192.168.1.40/hook</Address></ConsumerReference></Subscribe>").status);
        assertEquals(500, ask("/onvif/events_service", "<CreatePullPointSubscription xmlns=\"" + EV + "\"/>").status);
    }

    @Test
    public void theNotifyIsAPlainHttpPost() throws Exception {
        try (java.net.ServerSocket server = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            String[] got = new String[1];
            Thread t = new Thread(() -> {
                try (java.net.Socket c = server.accept()) {
                    java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
                    StringBuilder head = new StringBuilder();
                    int length = 0;
                    for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) {
                        head.append(line).append('\n');
                        if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) length = Integer.parseInt(line.substring(15).trim());
                    }
                    char[] body = new char[length];
                    for (int n = 0; n < length; ) n += in.read(body, n, length - n);
                    got[0] = head + "\n" + new String(body);
                    c.getOutputStream().write("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n".getBytes("US-ASCII"));
                } catch (java.io.IOException ignored) {}
            });
            t.start();
            String url = "http://127.0.0.1:" + server.getLocalPort() + "/api/webhook/x?y=1";
            assertTrue(OnvifEvents.httpPost(url, "<x/>"));
            t.join(5_000);
            assertTrue(got[0], got[0].startsWith("POST /api/webhook/x?y=1 HTTP/1.1\n"));
            assertTrue(got[0].contains("Content-Type: application/soap+xml"));
            assertTrue(got[0].endsWith("\n<x/>"));
        }
        // Nobody there: false, quickly
        assertFalse(OnvifEvents.httpPost("http://127.0.0.1:1/", "<x/>"));
        assertEquals(null, OnvifEvents.consumer("https://192.168.1.40/hook"));
        assertEquals(null, OnvifEvents.consumer("http:///nohost"));
    }

    @Test
    public void eventPropertiesNameTheMotionTopic() {
        String p = ask("/onvif/events_service", "<GetEventProperties xmlns=\"" + EV + "\"/>").body;
        assertTrue(p.contains("<tns1:RuleEngine"));
        assertTrue(p.contains("<CellMotionDetector"));
        assertTrue(p.contains("Name=\"IsMotion\""));
        assertTrue(p.contains("<tns1:VideoSource"));
        assertTrue(p.contains("<MotionAlarm"));
        assertTrue(p.contains("Name=\"State\""));
    }

    @Test
    public void spansAreDurationsOrEndTimes() {
        assertEquals(60_000, OnvifEvents.spanMs("PT60S", 0));
        assertEquals(60_000, OnvifEvents.spanMs("PT1M", 0));
        assertEquals(500, OnvifEvents.spanMs("PT0.5S", 0));
        assertEquals(3_600_000 + 120_000, OnvifEvents.spanMs("PT1H2M", 0));
        long now = Onvif.parseTime("2026-01-01T00:00:00Z");
        assertEquals(30_000, OnvifEvents.spanMs("2026-01-01T00:00:30Z", now));
        assertEquals(0, OnvifEvents.spanMs("soon", now));
        assertNotNull(OnvifEvents.time(0));
    }
}
