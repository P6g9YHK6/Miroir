package com.miroir.control;

import android.os.Looper;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ControlSessionTest {

    private static final class FakeInput implements InputBackend {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        List<String> features = Arrays.asList(TOUCH, TEXT, BACK);
        @Override public List<String> features() { return features; }
        @Override public void touch(int a, int p, float x, float y) { log.add("touch " + a + " " + p + " " + x + " " + y); }
        @Override public void scroll(float x, float y, float dx, float dy) { log.add("scroll"); }
        @Override public void text(String t) { log.add("text " + t); }
        @Override public void key(String n) { log.add("key " + n); }
        @Override public void button(String n) { log.add("button " + n); }
        @Override public void release() { log.add("release"); }
    }

    /** A viewer talking to the session over a real WebSocket connection, on pipes. */
    private final class Viewer {
        final PipedOutputStream toPhone = new PipedOutputStream();
        final LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        final Thread thread;
        volatile boolean closed;

        Viewer(String address) throws Exception {
            PipedInputStream in = new PipedInputStream(toPhone, 1 << 16);
            ByteArrayOutputStream out = new ByteArrayOutputStream() {
                @Override public void flush() {
                    byte[] b = toByteArray();
                    reset();
                    int head = (b[1] & 0x7f) == 126 ? 4 : 2;
                    if ((b[0] & 0x0f) == 1) got.add(new String(b, head, b.length - head, StandardCharsets.UTF_8));
                }
            };
            thread = new Thread(() -> {
                try {
                    session.serve(new WebSocketConnection(in, out), () -> closed = true, address, address);
                } catch (IOException ignored) {}
            });
            thread.start();
        }

        Viewer send(String json) throws Exception {
            byte[] data = json.getBytes(StandardCharsets.UTF_8);
            toPhone.write(new byte[]{(byte) 0x81, (byte) (0x80 | data.length), 0, 0, 0, 0});
            toPhone.write(data);
            toPhone.flush();
            return this;
        }

        Viewer start() throws Exception { return send("{\"t\":\"start\"}"); }

        JSONObject next() throws Exception {
            String m = got.poll(3, TimeUnit.SECONDS);
            assertNotNull("no answer", m);
            return new JSONObject(m);
        }

        void expect(String state) throws Exception { assertEquals(state, next().getString("state")); }

        void leave() throws Exception { toPhone.close(); thread.join(3000); }
    }

    private long now = 1000;
    private FakeInput input = new FakeInput();
    private InputBackend backend = input;
    private volatile int askId;
    private volatile boolean asking;
    // The camera in the stream: off unless a test turns it on
    private volatile boolean cameraOn, cameraOnly;
    private final List<String> cameraLog = Collections.synchronizedList(new ArrayList<>());
    private final ControlSession session = new ControlSession(new ControlSession.Host() {
        @Override public void ask(int id, String who) { askId = id; asking = true; }
        @Override public void askOver() { asking = false; }
        @Override public void changed() {}
    }, () -> backend, new ControlSession.Camera() {
        @Override public boolean on() { return cameraOn; }
        @Override public boolean only() { return cameraOnly; }
        @Override public void command(JSONObject m) { cameraLog.add(m.toString()); }
    }, () -> now);

    @After public void tearDown() { session.shutdown(); }

    /** Waits until the session has handled what was sent, then runs the main thread's work. */
    private void settle() throws Exception {
        Thread.sleep(80);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void noneRefusesAndNothingGetsThrough() throws Exception {
        session.open(com.miroir.core.RemoteControl.Rights.NONE);
        assertFalse(session.available());
        Viewer v = new Viewer("a").start();
        v.expect("unavailable");
        v.send("{\"t\":\"text\",\"text\":\"x\"}");
        settle();
        assertTrue(input.log.isEmpty());
    }

    @Test
    public void unavailableWithoutTheAccessibilityPermission() throws Exception {
        backend = null;
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        assertFalse(session.available());
        new Viewer("a").start().expect("unavailable");
    }

    @Test
    public void aTvOffersItsRemoteInsteadOfTouch() throws Exception {
        input.features = Arrays.asList(InputBackend.TOUCH, InputBackend.TEXT, InputBackend.BACK, InputBackend.RECENTS,
            InputBackend.NOTIFICATIONS, InputBackend.ROTATE, InputBackend.VOLUME_UP);
        session.setTv(true);
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        Viewer a = new Viewer("a").start();
        assertEquals("[\"text\",\"back\",\"volume_up\",\"up\",\"down\",\"left\",\"right\",\"select\",\"play_pause\"]",
            a.next().getJSONArray("features").toString());
        a.send("{\"t\":\"touch\",\"a\":0,\"p\":1,\"x\":0.5,\"y\":0.5}").send("{\"t\":\"button\",\"name\":\"select\"}")
            .send("{\"t\":\"button\",\"name\":\"recents\"}").send("{\"t\":\"button\",\"name\":\"play_pause\"}");
        settle();
        // No touch screen, no Recents: only the remote's keys reach the TV
        assertEquals(Arrays.asList("button select", "button play_pause"), input.log);
    }

    @Test
    public void unlimitedPassesInputOnAndLetsANewcomerTakeOver() throws Exception {
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        Viewer a = new Viewer("a").start();
        assertEquals(3, a.next().getJSONArray("features").length());
        a.send("{\"t\":\"touch\",\"a\":0,\"p\":1,\"x\":0.5,\"y\":7}").send("{\"t\":\"button\",\"name\":\"back\"}")
            .send("{\"t\":\"button\",\"name\":\"home\"}");
        settle();
        // Out of range is clamped, and a button the phone doesn't offer is dropped
        assertEquals(Arrays.asList("touch 0 1 0.5 1.0", "button back"), input.log);
        assertEquals("a", session.controllerName());

        Viewer b = new Viewer("b").start();
        b.expect("on");
        a.expect("ended");
        input.log.clear();
        a.send("{\"t\":\"text\",\"text\":\"late\"}");
        b.send("{\"t\":\"text\",\"text\":\"hi\"}");
        settle();
        assertEquals(Arrays.asList("release", "text hi"), input.log);
    }

    @Test
    public void requestNeedsAnAnswerAndAnApprovedViewerCanReconnect() throws Exception {
        session.open(com.miroir.core.RemoteControl.Rights.REQUEST);
        Viewer a = new Viewer("a").start();
        a.expect("asking");
        a.send("{\"t\":\"text\",\"text\":\"early\"}");
        settle();
        new Viewer("b").start().expect("busy");
        session.answer(askId + 1, true);
        assertNull("an answer to another request counts for nothing", session.controllerName());
        session.answer(askId, true);
        String grant = a.next().getString("grant");
        settle();
        assertTrue(input.log.isEmpty());
        assertFalse(asking);

        a.leave();
        assertNull(session.controllerName());
        new Viewer("a").send("{\"t\":\"start\",\"grant\":\"wrong\"}").expect("asking");
        session.answer(askId, false);
        new Viewer("a").send("{\"t\":\"start\",\"grant\":\"" + grant + "\"}").expect("on");

        // Taking control back also ends the approval
        session.stopControl();
        new Viewer("a").send("{\"t\":\"start\",\"grant\":\"" + grant + "\"}").expect("asking");
    }

    @Test
    public void approvingANewcomerEndsTheOthersControlAndApproval() throws Exception {
        session.open(com.miroir.core.RemoteControl.Rights.REQUEST);
        Viewer a = new Viewer("a").start();
        a.expect("asking");
        session.answer(askId, true);
        String grant = a.next().getString("grant");
        Viewer b = new Viewer("b").start();
        b.expect("asking");
        session.answer(askId, true);
        b.expect("on");
        a.expect("ended");
        new Viewer("a").send("{\"t\":\"start\",\"grant\":\"" + grant + "\"}").expect("asking");
    }

    @Test
    public void unansweredRequestsExpire() throws Exception {
        session.open(com.miroir.core.RemoteControl.Rights.REQUEST);
        Viewer a = new Viewer("a").start();
        a.expect("asking");
        int id = askId;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ControlSession.ASK_MS));
        a.expect("no_answer");
        assertFalse(asking);
        session.answer(id, true);
        assertNull(session.controllerName());
    }

    @Test
    public void threeRefusalsBlockTheAddressForAWhile() throws Exception {
        session.open(com.miroir.core.RemoteControl.Rights.REQUEST);
        Viewer a = new Viewer("a");
        for (int i = 0; i < 2; i++) {
            a.start().expect("asking");
            session.answer(askId, false);
            a.expect("denied");
        }
        // Hanging up counts too
        Viewer quitter = new Viewer("a").start();
        quitter.expect("asking");
        quitter.leave();
        a.start().expect("blocked");
        new Viewer("b").start().expect("asking");
        session.answer(askId, false);
        now += ControlSession.BLOCK_MS;
        a.start().expect("asking");
    }

    @Test
    public void pauseLowerRightsAndStopAllCutInput() throws Exception {
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        Viewer a = new Viewer("a").start();
        a.expect("on");
        session.setPaused(true);
        a.send("{\"t\":\"text\",\"text\":\"blind\"}");
        settle();
        assertEquals(Collections.singletonList("release"), input.log);
        session.setPaused(false);
        session.setRights(com.miroir.core.RemoteControl.Rights.REQUEST);
        a.expect("ended");
        assertNull(session.controllerName());
        session.setRights(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        a.start().expect("on");
        session.close();
        a.expect("ended");
        settle();
        assertTrue(a.closed);
        assertFalse(session.available());
    }

    @Test
    public void controlMovesToTheOtherPermissionAndBackWithoutAsking() throws Exception {
        session.open(com.miroir.core.RemoteControl.Rights.REQUEST);
        Viewer a = new Viewer("a").start();
        a.expect("asking");
        session.answer(askId, true);
        String grant = a.next().getString("grant");
        FakeInput other = new FakeInput();
        other.features = Collections.singletonList(InputBackend.TOUCH);
        backend = other;
        session.backendChanged();
        JSONObject now = a.next();
        assertEquals("on", now.getString("state"));
        assertEquals(1, now.getJSONArray("features").length());
        assertEquals(grant, now.getString("grant"));
        session.backendChanged();
        assertTrue("told once", a.got.isEmpty());
        backend = null;
        session.backendChanged();
        a.expect("unavailable");
        assertNull(session.controllerName());
    }

    @Test
    public void copiedTextOnlyGoesToWhoeverControls() throws Exception {
        session.open(com.miroir.core.RemoteControl.Rights.REQUEST);
        Viewer a = new Viewer("a").start();
        a.expect("asking");
        session.copied("secret");
        session.answer(askId, true);
        a.expect("on");
        session.copied("caf\u00e9");
        assertEquals("caf\u00e9", a.next().getString("clip"));
        session.setPaused(true);
        session.copied("paused");
        session.stopControl();
        session.copied("late");
        a.expect("ended");
        settle();
        assertTrue(a.got.isEmpty());
    }

    @Test
    public void nonsenseEndsTheConnection() throws Exception {
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        for (String bad : new String[]{"[]", "{}", "{\"t\":\"touch\",\"a\":9,\"p\":0,\"x\":0,\"y\":0}",
                "{\"t\":\"touch\",\"a\":0,\"p\":0,\"x\":\"NaN\",\"y\":0}"}) {
            Viewer v = new Viewer("a").start();
            v.expect("on");
            v.send(bad);
            v.thread.join(3000);
            assertFalse(bad, v.thread.isAlive());
        }
        settle();
        for (String l : input.log) assertEquals("release", l);
    }

    private static boolean sameSite(String origin, String host, boolean anyHost) {
        Map<String, String> h = new HashMap<>();
        if (origin != null) h.put("origin", origin);
        if (host != null) h.put("host", host);
        return ControlSession.isSameSite(h, anyHost);
    }

    @Test
    public void otherWebsitesAreKeptOut() {
        assertTrue(sameSite("http://192.168.1.5:8080", "192.168.1.5:8080", false));
        assertTrue(sameSite("https://miroir.local:8080", "Miroir.local:8080", false));
        assertTrue(sameSite("http://[fe80::1]:8080", "[fe80::1]:8080", false));
        assertTrue(sameSite("https://phone.example.org", "phone.example.org", true));
        assertFalse(sameSite("https://evil.example", "192.168.1.5:8080", true));
        assertFalse(sameSite("http://192.168.1.5", "192.168.1.5:8080", true));
        assertFalse(sameSite("null", "192.168.1.5:8080", true));
        assertFalse(sameSite(null, "192.168.1.5:8080", true));
        assertFalse(sameSite("http://192.168.1.5:8080", null, true));
        // Their own name, pointed at the phone
        assertFalse(sameSite("http://evil.example:8080", "evil.example:8080", false));
        assertFalse(sameSite("http://1.2.3.4.evil.example:8080", "1.2.3.4.evil.example:8080", false));
        assertFalse(sameSite("http://evil.example#.local", "evil.example#.local", false));
        assertFalse(sameSite("http://x@evil.example", "x@evil.example", false));
        assertTrue(sameSite("http://phone.lan:8080", "phone.lan:8080", false));
        assertFalse(sameSite("http://miroir.local.evil.example", "miroir.local.evil.example", false));
    }

    @Test
    public void theCameraAloneCanBeControlledButNotTheScreen() throws Exception {
        cameraOn = true;
        cameraOnly = true;
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        assertTrue(session.available());
        Viewer v = new Viewer("a").start();
        assertEquals("[\"camera\"]", v.next().getJSONArray("features").toString());
        v.send("{\"t\":\"touch\",\"a\":0,\"p\":1,\"x\":0.5,\"y\":0.5}")
            .send("{\"t\":\"camera\",\"torch\":true,\"zoom\":7,\"other\":1}");
        settle();
        assertTrue(input.log.isEmpty());
        assertEquals(1, cameraLog.size());
        JSONObject got = new JSONObject(cameraLog.get(0));
        assertTrue(got.getBoolean("torch"));
        // Kept between 0 and 1, and nothing the session doesn't know passes
        assertEquals(1.0, got.getDouble("zoom"), 0);
        assertFalse(got.has("other"));
    }

    @Test
    public void theCameraKeysAreWhatTheServiceReads() throws Exception {
        assertEquals("[torch, focus, pause, restart, swap]", java.util.Arrays.toString(ControlSession.CAMERA_KEYS));
        cameraOn = true;
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        Viewer v = new Viewer("a").start();
        v.next();
        v.send("{\"t\":\"camera\",\"zoom\":-3,\"focus\":true,\"swap\":false}");
        settle();
        assertEquals(1, cameraLog.size());
        JSONObject got = new JSONObject(cameraLog.get(0));
        assertEquals(0.0, got.getDouble("zoom"), 0);
        assertTrue(got.getBoolean("focus"));
        assertFalse(got.getBoolean("swap"));
        assertEquals(3, got.length());
    }

    @Test
    public void aCameraZoomThatIsNoNumberEndsTheConnection() throws Exception {
        cameraOn = true;
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        Viewer v = new Viewer("a").start();
        v.next();
        v.send("{\"t\":\"camera\",\"zoom\":\"NaN\"}");
        v.thread.join(3000);
        assertTrue(v.closed || !v.thread.isAlive());
        assertTrue(cameraLog.isEmpty());
    }

    @Test
    public void theCameraNeedsNoWayToTouchTheScreen() throws Exception {
        backend = null;
        cameraOn = true;
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        assertTrue(session.available());
        Viewer v = new Viewer("a").start();
        assertEquals("[\"camera\"]", v.next().getJSONArray("features").toString());
    }

    @Test
    public void theCameraOnTopComesWithTheScreen() throws Exception {
        cameraOn = true;
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        Viewer v = new Viewer("a").start();
        assertEquals(4, v.next().getJSONArray("features").length());
        v.send("{\"t\":\"text\",\"text\":\"x\"}").send("{\"t\":\"camera\",\"focus\":false}");
        settle();
        assertEquals(Collections.singletonList("text x"), input.log);
        assertEquals(1, cameraLog.size());
    }

    @Test
    public void thePrivacyPauseCanBeLiftedWhilePaused() throws Exception {
        cameraOn = true;
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        Viewer v = new Viewer("a").start();
        v.next();
        session.setPaused(true);
        v.send("{\"t\":\"text\",\"text\":\"x\"}").send("{\"t\":\"camera\",\"pause\":false}");
        settle();
        assertFalse(input.log.contains("text x"));
        assertEquals(Collections.singletonList("{\"pause\":false}"), cameraLog);
    }

    @Test
    public void onlyTheControllerReachesTheCamera() throws Exception {
        cameraOn = true;
        session.open(com.miroir.core.RemoteControl.Rights.REQUEST);
        Viewer v = new Viewer("a");
        v.send("{\"t\":\"camera\",\"restart\":true}");
        settle();
        assertTrue(cameraLog.isEmpty());
    }

    @Test
    public void controlEndsWhenTheCameraAloneGoesAway() throws Exception {
        backend = null;
        cameraOn = true;
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        Viewer v = new Viewer("a").start();
        v.next();
        cameraOn = false;
        session.backendChanged();
        v.expect("unavailable");
        assertFalse(session.available());
    }

    @Test
    public void aBadCameraMessageEndsTheConnection() throws Exception {
        cameraOn = true;
        session.open(com.miroir.core.RemoteControl.Rights.UNLIMITED);
        Viewer v = new Viewer("a").start();
        v.next();
        v.send("{\"t\":\"camera\",\"torch\":\"maybe\"}");
        v.thread.join(3000);
        assertTrue(v.closed || !v.thread.isAlive());
        assertTrue(cameraLog.isEmpty());
    }
}
