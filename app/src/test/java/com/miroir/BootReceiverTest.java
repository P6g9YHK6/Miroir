package com.miroir;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.Application;
import android.app.NotificationManager;
import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.shadows.ShadowSettings;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BootReceiverTest {

    private static Application app() { return RuntimeEnvironment.getApplication(); }

    private static void boot() { new BootReceiver().onReceive(app(), new Intent(Intent.ACTION_BOOT_COMPLETED)); }

    private static NotificationManager notifications() { return (NotificationManager) app().getSystemService(android.content.Context.NOTIFICATION_SERVICE); }

    @Test public void doesNothingUnlessAsked() {
        ShadowSettings.setCanDrawOverlays(true);
        boot();
        assertNull(Shadows.shadowOf(app()).getNextStartedActivity());
        assertEquals(0, Shadows.shadowOf(notifications()).size());
    }

    @Test public void opensMiroirWhenItMayDrawOverOtherApps() {
        new Settings(app()).putBoolean(Settings.KEY_START_ON_BOOT, true);
        ShadowSettings.setCanDrawOverlays(true);
        boot();
        Intent opened = Shadows.shadowOf(app()).getNextStartedActivity();
        assertNotNull(opened);
        assertEquals(BootReceiver.ACTION_BOOT_START, opened.getAction());
        assertTrue(BootReceiver.claim());
        // Once only: a later BOOT_START from another app may not show over the lock screen
        assertFalse(BootReceiver.claim());
    }

    @Test public void leavesANotificationOtherwise() {
        new Settings(app()).putBoolean(Settings.KEY_START_ON_BOOT, true);
        ShadowSettings.setCanDrawOverlays(false);
        boot();
        assertNull(Shadows.shadowOf(app()).getNextStartedActivity());
        assertEquals(1, Shadows.shadowOf(notifications()).size());
        assertFalse(BootReceiver.claim());
    }

    @Test public void ignoresOtherBroadcasts() {
        new Settings(app()).putBoolean(Settings.KEY_START_ON_BOOT, true);
        ShadowSettings.setCanDrawOverlays(true);
        new BootReceiver().onReceive(app(), new Intent(Intent.ACTION_TIME_CHANGED));
        assertNull(Shadows.shadowOf(app()).getNextStartedActivity());
    }

    @Test public void theCameraAloneStartsWithoutTheScreenCapturePrompt() {
        ShadowApplication shadow = Shadows.shadowOf(app());
        shadow.grantPermissions(Manifest.permission.CAMERA);
        new Settings(app()).putInt(CameraSource.KEY_MODE, Compositor.INSTEAD);
        MainActivity a = Robolectric.buildActivity(MainActivity.class,
            new Intent(app(), MainActivity.class).setAction("com.miroir.START_STREAM")).create().start().resume().get();
        Intent started = null;
        for (Intent i; (i = shadow.getNextStartedService()) != null; ) {
            if (MiroirService.ACTION_START_CAMERA.equals(i.getAction())) started = i;
        }
        assertNotNull("no camera-only start", started);
        assertFalse(started.hasExtra(MiroirService.EXTRA_DATA));
        for (org.robolectric.shadows.ShadowActivity.IntentForResult r; (r = Shadows.shadowOf(a).getNextStartedActivityForResult()) != null; ) {
            assertEquals("asked for screen capture", "android.content.pm.action.REQUEST_PERMISSIONS", r.intent.getAction());
        }
    }

    @Test public void theScreenStillAsks() {
        new Settings(app()).putInt(CameraSource.KEY_MODE, 0);
        MainActivity a = Robolectric.buildActivity(MainActivity.class,
            new Intent(app(), MainActivity.class).setAction("com.miroir.START_STREAM")).create().start().resume().get();
        boolean asked = false;
        for (org.robolectric.shadows.ShadowActivity.IntentForResult r; (r = Shadows.shadowOf(a).getNextStartedActivityForResult()) != null; ) {
            if (!"android.content.pm.action.REQUEST_PERMISSIONS".equals(r.intent.getAction())) asked = true;
        }
        assertTrue(asked);
    }
}
