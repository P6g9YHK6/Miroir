package com.miroir;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import android.view.View;

import java.io.ByteArrayInputStream;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
/** The remote control's setup screen, which stays in the app. */
public class ControlSetupTest {

    @Test
    public void nothingIsOnOrSetUpByDefault() {
        com.miroir.core.Modules.install(AppModules.create());
        assertFalse(MiroirService.remoteControl().hasInput());
        assertEquals(com.miroir.core.RemoteControl.Wireless.NOT_SET_UP, MiroirService.remoteControl().wireless(RuntimeEnvironment.getApplication()));
        // The setup screen does nothing before its explanation is accepted
        ControlSetupActivity a = Robolectric.buildActivity(ControlSetupActivity.class).setup().get();
        assertEquals(View.VISIBLE, a.findViewById(R.id.btn_setup_accept).getVisibility());
        assertEquals(View.GONE, a.findViewById(R.id.setup_steps).getVisibility());
        a.findViewById(R.id.btn_setup_accept).performClick();
        assertEquals(View.VISIBLE, a.findViewById(R.id.setup_steps).getVisibility());
        assertEquals(View.GONE, a.findViewById(R.id.setup_paired).getVisibility());
        assertFalse(com.miroir.control.WirelessDebugging.isSetUp(a));
    }

    /** Each step says it's done as soon as it is, also when Android hides the settings from apps. */
    @Test
    public void setupStepsTickOffByThemselves() throws Exception {
        org.robolectric.android.controller.ActivityController<ControlSetupActivity> c = Robolectric.buildActivity(ControlSetupActivity.class);
        ControlSetupActivity a = c.get();
        new Settings(a).putBoolean(Settings.KEY_WIRELESS_ACCEPTED, true);
        c.setup();
        java.io.File pairing = new java.io.File(a.getNoBackupFilesDir(), "debugging.crt");
        try {
            assertEquals("", ticked(a));
            assertEquals(View.VISIBLE, a.findViewById(R.id.btn_setup_about).getVisibility());

            android.provider.Settings.Global.putInt(a.getContentResolver(), android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1);
            assertEquals("1", ticked(a));
            // No more telling to turn on what's on
            assertEquals(View.GONE, a.findViewById(R.id.btn_setup_about).getVisibility());

            android.provider.Settings.Global.putInt(a.getContentResolver(), "adb_wifi_enabled", 1);
            assertEquals("12", ticked(a));

            // Android 17 says both are off whatever the truth, but the phone announces itself
            android.provider.Settings.Global.putInt(a.getContentResolver(), android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0);
            android.provider.Settings.Global.putInt(a.getContentResolver(), "adb_wifi_enabled", 0);
            assertEquals("", ticked(a));
            java.lang.reflect.Field found = ControlSetupActivity.class.getDeclaredField("found");
            found.setAccessible(true);
            found.set(a, true);
            assertEquals("12", ticked(a));

            assertEquals(true, pairing.createNewFile());
            assertEquals("123", ticked(a));
            assertEquals(View.GONE, a.findViewById(R.id.btn_setup_pair).getVisibility());
            assertEquals(View.VISIBLE, a.findViewById(R.id.setup_unpair).getVisibility());
        } finally {
            pairing.delete();
            c.pause().stop().destroy();
        }
    }

    private static String ticked(ControlSetupActivity a) {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
        String done = "";
        int[] ticks = {R.id.tv_setup_step1_done, R.id.tv_setup_step2_done, R.id.tv_setup_step3_done};
        for (int i = 0; i < ticks.length; i++) if (a.findViewById(ticks[i]).getVisibility() == View.VISIBLE) done += i + 1;
        return done;
    }

    /** Opening Android's settings isn't enough to find Miroir in a long list: its row has to flash. */
    @Test
    public void settingsOpenAtTheRightRow() {
        android.content.Intent i = MainActivity.highlight(new android.content.Intent("x"), "row");
        assertEquals("row", i.getStringExtra(":settings:fragment_args_key"));
        assertEquals("row", i.getBundleExtra(":settings:show_fragment_args").getString(":settings:fragment_args_key"));
    }

}
