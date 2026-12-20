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
public class InputSourcesTest {

    private final List<String> log = new ArrayList<>();

    private final class Fake implements InputBackend {
        final String name;
        Fake(String name) { this.name = name; }
        @Override public List<String> features() { return Collections.singletonList(name); }
        @Override public void touch(int a, int p, float x, float y) { log.add(name + " touch"); }
        @Override public void scroll(float x, float y, float dx, float dy) { log.add(name + " scroll"); }
        @Override public void text(String t) { log.add(name + " text"); }
        @Override public void key(String k) { log.add(name + " " + k); }
        @Override public void button(String b) { log.add(name + " button"); }
        @Override public void release() { log.add(name + " release"); }
    }

    private boolean inField = true;

    @Test
    public void withBothOnOnlyEditingATextFieldUsesAccessibility() {
        InputBackend both = new InputSources.Both(new Fake("w"), new Fake("a"), () -> inField);
        assertEquals(Collections.singletonList("w"), both.features());
        both.touch(0, 0, 0, 0);
        both.text("x");
        both.key("Backspace");
        both.key("Control+c");
        both.button("back");
        inField = false;
        both.text("x");
        both.key("Backspace");
        both.release();
        assertEquals(Arrays.asList("w touch", "a text", "a Backspace", "w Control+c", "w button",
            "w text", "w Backspace", "w release", "a release"), log);
    }

    @Test
    public void nothingIsOnOrSetUpByDefault() {
        assertNull(InputSources.active());
        assertEquals(WirelessDebugging.State.NOT_SET_UP, WirelessDebugging.state(RuntimeEnvironment.getApplication()));
        // The setup screen does nothing before its explanation is accepted
        ControlSetupActivity a = Robolectric.buildActivity(ControlSetupActivity.class).setup().get();
        assertEquals(View.VISIBLE, a.findViewById(R.id.btn_setup_accept).getVisibility());
        assertEquals(View.GONE, a.findViewById(R.id.setup_steps).getVisibility());
        a.findViewById(R.id.btn_setup_accept).performClick();
        assertEquals(View.VISIBLE, a.findViewById(R.id.setup_steps).getVisibility());
        assertEquals(View.GONE, a.findViewById(R.id.setup_paired).getVisibility());
        assertFalse(WirelessDebugging.isSetUp(a));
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

    @Test
    @Config(sdk = 29)
    public void androidTenHasNoWirelessDebugging() {
        assertEquals(WirelessDebugging.State.UNSUPPORTED, WirelessDebugging.state(RuntimeEnvironment.getApplication()));
    }

    @Test
    public void debuggingKeyHasAValidCertificateInAnyLanguage() throws Exception {
        Locale before = Locale.getDefault();
        try {
            // Writes numbers with its own digits
            Locale.setDefault(Locale.forLanguageTag("ar-EG"));
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            KeyPair pair = g.generateKeyPair();
            X509Certificate c = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(WirelessDebugging.selfSigned(pair)));
            c.checkValidity();
            c.verify(pair.getPublic());
            assertEquals(pair.getPublic(), c.getPublicKey());
        } finally {
            Locale.setDefault(before);
        }
    }
}
