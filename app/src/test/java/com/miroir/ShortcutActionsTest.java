package com.miroir;

import android.Manifest;
import android.content.Intent;
import android.content.res.XmlResourceParser;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What launcher shortcuts and adb can start, and that the README says so. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ShortcutActionsTest {

    private static ActivityController<MainActivity> launch(String action) {
        Intent i = new Intent(RuntimeEnvironment.getApplication(), MainActivity.class).setAction("com.miroir." + action);
        return Robolectric.buildActivity(MainActivity.class, i).create().start().resume();
    }

    private static ActivityController<MainActivity> launch(Intent i) {
        return Robolectric.buildActivity(MainActivity.class, i.setClass(RuntimeEnvironment.getApplication(), MainActivity.class))
            .create().start().resume();
    }

    /** The screen capture consent, not the notification permission asked on every launch. */
    private static boolean asksForCapture(MainActivity a) {
        boolean asked = false;
        for (org.robolectric.shadows.ShadowActivity.IntentForResult r; (r = Shadows.shadowOf(a).getNextStartedActivityForResult()) != null; ) {
            if (!"android.content.pm.action.REQUEST_PERMISSIONS".equals(r.intent.getAction())) asked = true;
        }
        return asked;
    }

    private static Settings settings() { return new Settings(RuntimeEnvironment.getApplication()); }

    @Test
    public void everyShortcutStartsSomething() throws Exception {
        List<String> found = new ArrayList<>();
        XmlResourceParser x = RuntimeEnvironment.getApplication().getResources().getXml(R.xml.shortcuts);
        for (int e = x.getEventType(); e != XmlPullParser.END_DOCUMENT; e = x.next()) {
            if (e == XmlPullParser.START_TAG && "intent".equals(x.getName())) {
                found.add(x.getAttributeValue("http://schemas.android.com/apk/res/android", "action"));
            }
        }
        assertFalse(found.isEmpty());
        for (String a : found) {
            assertTrue(a + " is a shortcut nothing answers", Arrays.asList(MainActivity.ACTIONS).contains(a.replace("com.miroir.", "")));
        }
    }

    @Test
    public void theReadmeListsEveryAction() throws Exception {
        File readme = new File("../README.md");
        if (!readme.exists()) readme = new File("README.md");
        String text = new String(Files.readAllBytes(readme.toPath()), StandardCharsets.UTF_8);
        for (String a : MainActivity.ACTIONS) assertTrue("README doesn't mention com.miroir." + a, text.contains(a));
    }

    @Test
    public void startAsksForTheCapture() {
        ActivityController<MainActivity> c = launch("START_STREAM");
        assertTrue(asksForCapture(c.get()));
        c.destroy();
    }

    @Test
    public void autoQualityGoesOnAndOff() {
        ActivityController<MainActivity> c = launch("AUTO_QUALITY");
        assertTrue(settings().getBoolean(Settings.KEY_AUTO_QUALITY, false));
        c.destroy();
        c = launch(new Intent("com.miroir.AUTO_QUALITY").putExtra("on", false));
        assertFalse(settings().getBoolean(Settings.KEY_AUTO_QUALITY, true));
        c.destroy();
    }

    @Test
    public void controlCanOnlyBeTakenAway() {
        settings().putString(Settings.KEY_CONTROL, ControlSession.Rights.UNLIMITED.name());
        ActivityController<MainActivity> c = launch("CONTROL_OFF");
        assertEquals(ControlSession.Rights.NONE.name(), settings().getString(Settings.KEY_CONTROL, ""));
        c.destroy();
        for (String a : MainActivity.ACTIONS) assertFalse(a + " sounds like it turns control on", a.startsWith("CONTROL_") && !a.equals("CONTROL_OFF"));
    }

    @Test
    public void cameraNeedsACamera() {
        ActivityController<MainActivity> c = launch("CAMERA_INSTEAD");
        // No camera in Robolectric: says so, leaves the setting alone and doesn't start
        assertEquals(c.get().getString(R.string.no_camera), org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertEquals(0, settings().getInt(CameraPage.KEY_MODE, 0));
        assertFalse(asksForCapture(c.get()));
        c.destroy();
    }

    @Test
    public void cameraPlacementFromAdb() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA);
        ActivityController<MainActivity> c = launch(new Intent("com.miroir.CAMERA_OFF")
            .putExtra("lens", "front").putExtra("corner", "top_right").putExtra("size", "large"));
        Settings s = settings();
        assertEquals(0, s.getInt(CameraPage.KEY_MODE, -1));
        assertTrue(s.getBoolean(CameraPage.KEY_FRONT, false));
        assertEquals(Compositor.TOP_RIGHT, s.getInt(CameraPage.KEY_CORNER, -1));
        assertEquals(Compositor.LARGE, s.getInt(CameraPage.KEY_SIZE, -1));
        c.destroy();
    }

    @Test
    public void pauseWithoutAStreamDoesNothing() {
        ActivityController<MainActivity> c = launch("PAUSE_STREAM");
        assertEquals(null, Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        c.destroy();
    }

    @Test
    public void qrCodeStartsTheStreamFirst() {
        ActivityController<MainActivity> c = launch("SHOW_QR");
        assertTrue(asksForCapture(c.get()));
        c.destroy();
    }

    @Test
    public void otherAppsCantNameSomethingElse() {
        ActivityController<MainActivity> c = launch("SET_PIN");
        assertFalse(asksForCapture(c.get()));
        c.destroy();
    }
}
