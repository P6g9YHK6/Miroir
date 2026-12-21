package com.miroir;

import android.content.res.Configuration;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MainActivityBindingTest {

    @Test
    public void createBindsAllKeyViews() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity activity = controller.create().get();

        assertNotNull(activity.findViewById(R.id.btn_toggle));
        assertNotNull(activity.findViewById(R.id.tv_url));
        assertNotNull(activity.findViewById(R.id.group_auth));
        assertNotNull(activity.findViewById(R.id.layout_pin_row));
        assertNotNull(activity.findViewById(R.id.layout_basic_row));
        assertNotNull(activity.findViewById(R.id.tv_pin));
        assertNotNull(activity.findViewById(R.id.edit_basic_user));
        assertNotNull(activity.findViewById(R.id.edit_basic_pass));

        controller.destroy();
    }

    @Test
    public void configurationChangeRebindsViewsWithoutCrashing() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity activity = controller.create().get();

        Configuration newConfig = new Configuration(activity.getResources().getConfiguration());
        newConfig.orientation = Configuration.ORIENTATION_LANDSCAPE;
        activity.onConfigurationChanged(newConfig);

        assertNotNull(activity.findViewById(R.id.btn_toggle));
        assertNotNull(activity.findViewById(R.id.group_auth));
        assertNotNull(activity.findViewById(R.id.tv_pin));

        controller.destroy();
    }

    /** A configuration change must keep the existing views and listeners (no re-inflate). */
    @Test
    public void configurationChangeDoesNotReinflateTheViewTree() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity activity = controller.create().get();

        android.view.View buttonBefore = activity.findViewById(R.id.btn_toggle);

        Configuration newConfig = new Configuration(activity.getResources().getConfiguration());
        newConfig.orientation = Configuration.ORIENTATION_LANDSCAPE;
        activity.onConfigurationChanged(newConfig);

        android.view.View buttonAfter = activity.findViewById(R.id.btn_toggle);

        assertSame("the same Button instance (with its original listener) must survive "
            + "a config change instead of being replaced by a freshly inflated one",
            buttonBefore, buttonAfter);

        controller.destroy();
    }

    /** Going back to a screen opened before another one started the stream. */
    @Test
    public void resumingShowsAStreamStartedElsewhere() throws Exception {
        java.lang.reflect.Field active = MiroirService.class.getDeclaredField("streamActive");
        active.setAccessible(true);
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        android.widget.TextView status = controller.get().findViewById(R.id.tv_status);
        assertEquals(controller.get().getString(R.string.status_stopped), status.getText().toString());
        try {
            controller.pause();
            active.set(null, true);
            controller.resume();
            assertEquals(controller.get().getString(R.string.state_live), status.getText().toString());
        } finally {
            active.set(null, false);
            controller.pause().stop().destroy();
        }
    }

    /** Every setting stays usable during a stream, and one changed goes to the service. */
    @Test
    public void settingsCanChangeDuringAStream() throws Exception {
        java.lang.reflect.Field active = MiroirService.class.getDeclaredField("streamActive");
        active.setAccessible(true);
        active.set(null, true);
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity activity = controller.get();
            for (int id : new int[]{R.id.btn_fps_60, R.id.switch_audio, R.id.switch_https, R.id.btn_cert_import,
                    R.id.switch_keep_awake, R.id.switch_mdns, R.id.switch_share_diagnostics, R.id.spinner_sample_rate, R.id.spinner_channels,
                    R.id.spinner_encoding, R.id.edit_port, R.id.switch_auto_restart, R.id.radio_auth_pin,
                    R.id.switch_control, R.id.btn_size_480, R.id.edit_width, R.id.edit_fps, R.id.spinner_video_codec, R.id.spinner_audio_codec, R.id.btn_pin_regen,
                    R.id.btn_basic_regen, R.id.edit_basic_user, R.id.edit_basic_pass, R.id.btn_preset_gaming}) {
                assertTrue(activity.getResources().getResourceEntryName(id), activity.findViewById(id).isEnabled());
            }
            org.robolectric.shadows.ShadowApplication app =
                org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication());
            while (app.getNextStartedService() != null) { }

            activity.findViewById(R.id.btn_fps_60).performClick();
            activity.findViewById(R.id.btn_fps_15).performClick();
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(500));
            android.content.Intent sent = app.getNextStartedService();
            assertNotNull("the stream wasn't told", sent);
            assertEquals(MiroirService.ACTION_SETTINGS, sent.getAction());
            assertEquals(15, sent.getIntExtra(MiroirService.EXTRA_FPS, 0));
            assertNull("two quick changes count as one", app.getNextStartedService());
        } finally {
            active.set(null, false);
            controller.pause().stop().destroy();
        }
    }

    /** The phone's battery, heat and Wi-Fi stay on the phone until asked, and the choice is kept. */
    @Test
    public void diagnosticsSharingIsOffUntilAsked() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            android.widget.CompoundButton share = controller.get().findViewById(R.id.switch_share_diagnostics);
            assertFalse(share.isChecked());
            share.setChecked(true);
            assertTrue(new Settings(controller.get()).getBoolean(Settings.KEY_SHARE_DIAGNOSTICS, false));
        } finally {
            controller.pause().stop().destroy();
        }
    }

    /** Auto quality's locks show with it, save, and say why when another setting holds them. */
    @Test
    public void autoQualityLocksKeepValuesAndExplainTheForcedOnes() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        Settings saved = new Settings(a);
        android.view.View quality = a.findViewById(R.id.btn_lock_quality), size = a.findViewById(R.id.btn_lock_size),
            fps = a.findViewById(R.id.btn_lock_fps);
        assertEquals("hidden while auto is off", android.view.View.GONE, fps.getVisibility());

        a.findViewById(R.id.switch_auto_quality).performClick();
        for (android.view.View lock : new android.view.View[]{quality, size, fps})
            assertEquals(android.view.View.VISIBLE, lock.getVisibility());
        assertEquals(a.getString(R.string.lock_fps_free), fps.getContentDescription().toString());

        fps.performClick();
        assertEquals(AutoQuality.FPS, saved.getInt(Settings.KEY_AUTO_LOCKS, 0));
        assertTrue(fps.isSelected());
        assertEquals(a.getString(R.string.lock_fps_kept), fps.getContentDescription().toString());
        assertEquals(a.getString(R.string.lock_fps_kept), fps.getTooltipText().toString());

        // Pixels hold the size: locked whatever its own setting, and touching it only explains
        a.findViewById(R.id.btn_unit_px).performClick();
        assertTrue(size.isSelected());
        assertEquals(a.getString(R.string.lock_size_forced), size.getTooltipText().toString());
        assertEquals(a.getString(R.string.lock_size_forced), size.getContentDescription().toString());
        size.performClick();
        assertEquals("a held lock doesn't change its setting", AutoQuality.FPS, saved.getInt(Settings.KEY_AUTO_LOCKS, 0));
        a.findViewById(R.id.btn_unit_percent).performClick();
        assertFalse(size.isSelected());

        quality.performClick();
        size.performClick();
        assertEquals(AutoQuality.QUALITY | AutoQuality.SIZE | AutoQuality.FPS, saved.getInt(Settings.KEY_AUTO_LOCKS, 0));
        android.widget.TextView now = a.findViewById(R.id.tv_auto_now);
        assertEquals(a.getString(R.string.auto_all_locked), now.getText().toString());
        assertEquals(android.view.View.VISIBLE, now.getVisibility());

        a.findViewById(R.id.switch_auto_quality).performClick();
        assertEquals(android.view.View.GONE, fps.getVisibility());
        assertEquals(android.view.View.GONE, now.getVisibility());
        controller.pause().stop().destroy();
    }

    /** The usual sizes and frame rates are one tap away, and any other can be typed. */
    @Test
    public void sizeAndFrameRateCanBePickedOrTyped() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        Settings saved = new Settings(a);
        android.widget.EditText w = a.findViewById(R.id.edit_width), h = a.findViewById(R.id.edit_height),
            fps = a.findViewById(R.id.edit_fps);

        assertEquals("a share of the screen by default", 100, saved.getInt(Settings.KEY_SIZE_PERCENT, 100));
        assertEquals("no pixel fields for a share of the screen", android.view.View.GONE, w.getVisibility());
        a.findViewById(R.id.btn_size_480).performClick();
        assertEquals(50, saved.getInt(Settings.KEY_SIZE_PERCENT, 0));
        assertTrue(a.findViewById(R.id.btn_size_480).isSelected());
        assertTrue(((android.widget.TextView) a.findViewById(R.id.btn_size_480)).getText().toString().contains("50%"));
        android.widget.TextView hint = a.findViewById(R.id.tv_size_hint);
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
        int[] half = MiroirService.scaled(m.widthPixels, m.heightPixels, 50);
        assertTrue("says how many pixels that is now: " + hint.getText(),
            hint.getText().toString().contains(half[0] + " × " + half[1]));

        a.findViewById(R.id.btn_unit_px).performClick();
        assertEquals(true, saved.getBoolean(Settings.KEY_SIZE_PX, false));
        assertEquals(android.view.View.VISIBLE, w.getVisibility());
        assertTrue(((android.widget.TextView) a.findViewById(R.id.btn_size_480)).getText().toString().contains("480p"));
        a.findViewById(R.id.btn_size_1080).performClick();
        assertEquals("1920", w.getText().toString());
        assertEquals("the share is kept for later", 50, saved.getInt(Settings.KEY_SIZE_PERCENT, 0));
        assertEquals(false, saved.getBoolean(Settings.KEY_EXACT_SIZE, true));

        type(w, "1000");
        type(h, "801");
        assertEquals(1000, saved.getInt(Settings.KEY_MAX_WIDTH, 0));
        assertEquals("odd sizes can't be encoded", 800, saved.getInt(Settings.KEY_MAX_HEIGHT, 0));
        assertEquals(true, saved.getBoolean(Settings.KEY_EXACT_SIZE, false));
        for (int id : new int[]{R.id.btn_size_480, R.id.btn_size_720, R.id.btn_size_1080})
            assertEquals("a typed size is none of the usual ones", false, a.findViewById(id).isSelected());

        type(w, "20");
        assertEquals("an impossible size is put back", "1000", w.getText().toString());

        type(fps, "48");
        assertEquals(48, saved.getInt(Settings.KEY_FPS, 0));
        type(fps, "");
        assertEquals("48", fps.getText().toString());
        a.findViewById(R.id.btn_fps_30).performClick();
        assertEquals("30", fps.getText().toString());
        controller.pause().stop().destroy();
    }

    /** The built-in certificate doesn't work on every phone, so only the user's own keeps HTTPS on. */
    @Test
    public void httpsStaysOnWithTheUsersCertificate() throws Exception {
        android.content.Context ctx = org.robolectric.RuntimeEnvironment.getApplication();
        assertEquals(false, httpsAfterReopening(true));
        UserCertificate.install(ctx, getClass().getClassLoader().getResourceAsStream("certs/modern.p12"), "test-pass");
        try {
            assertEquals(true, httpsAfterReopening(true));
            assertEquals(false, httpsAfterReopening(false));
        } finally {
            UserCertificate.remove(ctx);
        }
    }

    private static boolean httpsAfterReopening(boolean on) {
        ActivityController<MainActivity> first = Robolectric.buildActivity(MainActivity.class).setup();
        androidx.appcompat.widget.SwitchCompat https = first.get().findViewById(R.id.switch_https);
        https.setChecked(on);
        first.pause().stop().destroy();
        ActivityController<MainActivity> again = Robolectric.buildActivity(MainActivity.class).setup();
        https = again.get().findViewById(R.id.switch_https);
        assertEquals(https.isChecked() ? android.view.View.VISIBLE : android.view.View.GONE,
            again.get().findViewById(R.id.layout_cert).getVisibility());
        again.pause().stop().destroy();
        return https.isChecked();
    }

    private static void type(android.widget.EditText field, String text) {
        field.requestFocus();
        field.setText(text);
        field.clearFocus();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    }
}
