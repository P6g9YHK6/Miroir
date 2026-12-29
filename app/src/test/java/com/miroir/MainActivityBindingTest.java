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
            for (int id : new int[]{R.id.bar_fps, R.id.btn_source_sound_none, R.id.switch_https, R.id.btn_cert_import,
                    R.id.switch_keep_awake, R.id.switch_mdns, R.id.switch_share_diagnostics, R.id.btn_quality_custom, R.id.btn_channels_mono,
                    R.id.btn_quality_music, R.id.edit_port, R.id.switch_auto_restart, R.id.radio_auth_pin,
                    R.id.switch_control, R.id.bar_size, R.id.value_size, R.id.value_fps, R.id.btn_codec_h264, R.id.btn_audio_opus, R.id.btn_pin_regen,
                    R.id.btn_basic_regen, R.id.edit_basic_user, R.id.edit_basic_pass, R.id.btn_preset_gaming}) {
                assertTrue(activity.getResources().getResourceEntryName(id), activity.findViewById(id).isEnabled());
            }
            org.robolectric.shadows.ShadowApplication app =
                org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication());
            while (app.getNextStartedService() != null) { }

            slide(activity.findViewById(R.id.bar_fps), 60);
            slide(activity.findViewById(R.id.bar_fps), 15);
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

    /** The usual sizes and frame rates are a drag away, and touching a value opens the number pad for any other. */
    @Test
    public void sizeAndFrameRateCanBeSlidOrTyped() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        Settings saved = new Settings(a);

        assertEquals("a share of the screen by default", 100, saved.getInt(Settings.KEY_SIZE_PERCENT, 100));
        slide(a.findViewById(R.id.bar_size), 50);
        assertEquals(50, saved.getInt(Settings.KEY_SIZE_PERCENT, 0));
        assertEquals("50%", text(a, R.id.value_size));
        android.widget.TextView hint = a.findViewById(R.id.tv_size_hint);
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
        int[] half = MiroirService.scaled(m.widthPixels, m.heightPixels, 50);
        assertTrue("says how many pixels that is now: " + hint.getText(),
            hint.getText().toString().contains(half[0] + " × " + half[1]));

        a.findViewById(R.id.btn_unit_px).performClick();
        assertEquals(true, saved.getBoolean(Settings.KEY_SIZE_PX, false));
        slide(a.findViewById(R.id.bar_size), 1080);
        assertEquals(1920, saved.getInt(Settings.KEY_MAX_WIDTH, 0));
        assertEquals("1080p", text(a, R.id.value_size));
        assertEquals("the share is kept for later", 50, saved.getInt(Settings.KEY_SIZE_PERCENT, 0));
        assertEquals(false, saved.getBoolean(Settings.KEY_EXACT_SIZE, true));

        // In pixels, the box asks for a width and a height
        android.widget.EditText[] fields = typeIn(a, R.id.value_size, "1000", "801");
        assertEquals(2, fields.length);
        assertEquals(1000, saved.getInt(Settings.KEY_MAX_WIDTH, 0));
        assertEquals("odd sizes can't be encoded", 800, saved.getInt(Settings.KEY_MAX_HEIGHT, 0));
        assertEquals(true, saved.getBoolean(Settings.KEY_EXACT_SIZE, false));
        assertEquals("1000 × 800", text(a, R.id.value_size));

        fields = typeIn(a, R.id.value_size, "20", "800");
        assertNotNull("an impossible size is refused, and says why", fields[0].getError());
        assertTrue("and the box stays open", org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing());
        assertEquals(1000, saved.getInt(Settings.KEY_MAX_WIDTH, 0));
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss();

        typeIn(a, R.id.value_fps, "48");
        assertEquals(48, saved.getInt(Settings.KEY_FPS, 0));
        assertEquals("48 fps", text(a, R.id.value_fps));
        slide(a.findViewById(R.id.bar_fps), 30);
        assertEquals("30 fps", text(a, R.id.value_fps));

        typeIn(a, R.id.value_quality, "55");
        assertEquals(55, saved.getInt(Settings.KEY_QUALITY, 0));
        assertEquals("55%", text(a, R.id.value_quality));
        controller.pause().stop().destroy();
    }

    /** Touching the number of viewers lists them, and the list follows them while open. */
    @Test
    public void viewerCountOpensTheList() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        android.view.View count = a.findViewById(R.id.tv_viewers);
        boolean named = false;
        for (android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction action : count.createAccessibilityNodeInfo().getActionList())
            if (action.getId() == android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
                && a.getString(R.string.viewers_show).contentEquals(action.getLabel())) named = true;
        assertTrue("says what touching it does", named);
        try {
            count.performClick();
            android.app.AlertDialog list = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertTrue(dialogText(list).contains(a.getString(R.string.viewers_none)));

            java.util.Map<String, String> chrome = new java.util.HashMap<>();
            chrome.put("user-agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
            Viewers.add("192.168.1.20", chrome, Viewers.MJPEG);
            java.util.Map<String, String> proxied = new java.util.HashMap<>();
            proxied.put("user-agent", "VLC/3.0.21 LibVLC/3.0.21");
            proxied.put("x-forwarded-for", "192.168.1.30");
            Viewers.add("10.0.0.2", proxied, Viewers.H264);
            org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
            String shown = dialogText(list);
            assertTrue(shown, shown.contains("Chrome · Windows") && shown.contains("192.168.1.20, MJPEG"));
            assertTrue(shown, shown.contains("VLC") && shown.contains(a.getString(R.string.viewer_via, "192.168.1.30", "10.0.0.2")));
        } finally {
            Viewers.clear();
            controller.pause().stop().destroy();
        }
    }

    private static String dialogText(android.app.AlertDialog dialog) {
        StringBuilder all = new StringBuilder();
        collectText(dialog.getWindow().getDecorView(), all);
        return all.toString();
    }

    private static void collectText(android.view.View v, StringBuilder out) {
        if (v instanceof android.widget.TextView) out.append(((android.widget.TextView) v).getText()).append('\n');
        if (v instanceof android.view.ViewGroup)
            for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) collectText(((android.view.ViewGroup) v).getChildAt(i), out);
    }

    /** The video format is two buttons side by side, and H.264 shows the quality as a bitrate. */
    @Test
    public void videoFormatIsAToggle() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        assertTrue(a.findViewById(R.id.btn_codec_mjpeg).isSelected());
        a.findViewById(R.id.btn_codec_h264).performClick();
        assertTrue(a.findViewById(R.id.btn_codec_h264).isSelected());
        assertFalse(a.findViewById(R.id.btn_codec_mjpeg).isSelected());
        assertEquals(MiroirService.CODEC_H264, new Settings(a).getString(Settings.KEY_VIDEO_CODEC, ""));
        assertTrue(text(a, R.id.value_quality), text(a, R.id.value_quality).endsWith("Mbps"));
        controller.pause().stop().destroy();
    }

    /** The bars read as sliders, with the value and what auto does with it. */
    @Test
    public void barsTellScreenReadersTheirValue() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        android.view.View bar = a.findViewById(R.id.bar_fps);
        android.view.accessibility.AccessibilityNodeInfo info = bar.createAccessibilityNodeInfo();
        assertEquals(android.widget.SeekBar.class.getName(), info.getClassName().toString());
        assertEquals(24, info.getRangeInfo().getCurrent(), 0.01);
        assertEquals("24 fps", String.valueOf(info.getStateDescription()));
        assertTrue(bar.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
        assertEquals("a step goes to the next usual value", "30 fps", text(a, R.id.value_fps));

        a.findViewById(R.id.switch_auto_quality).performClick();
        assertEquals(a.getString(R.string.value_as_set), text(a, R.id.now_fps));
        assertTrue(String.valueOf(bar.createAccessibilityNodeInfo().getStateDescription()).contains(a.getString(R.string.value_as_set)));
        a.findViewById(R.id.btn_lock_fps).performClick();
        assertEquals(a.getString(R.string.value_locked), text(a, R.id.now_fps));
        controller.pause().stop().destroy();
    }

    /** HTTPS stays as it was set, with the built-in certificate or the user's own. */
    @Test
    public void httpsStaysOnBetweenLaunches() throws Exception {
        android.content.Context ctx = org.robolectric.RuntimeEnvironment.getApplication();
        assertEquals(true, httpsAfterReopening(true));
        assertEquals(false, httpsAfterReopening(false));
        com.miroir.access.UserCertificate.install(ctx, getClass().getClassLoader().getResourceAsStream("certs/modern.p12"), "test-pass");
        try {
            assertEquals(true, httpsAfterReopening(true));
            assertEquals(false, httpsAfterReopening(false));
        } finally {
            com.miroir.access.UserCertificate.remove(ctx);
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

    private static String text(MainActivity a, int id) { return ((android.widget.TextView) a.findViewById(id)).getText().toString(); }

    /** Moves a bar the way a screen reader does. */
    static void slide(android.view.View bar, int value) {
        android.os.Bundle args = new android.os.Bundle();
        args.putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value);
        assertTrue(bar.performAccessibilityAction(android.R.id.accessibilityActionSetProgress, args));
    }

    /** Touches a value, types into the box that opens, and presses OK. Returns the box's fields. */
    private static android.widget.EditText[] typeIn(MainActivity a, int value, String... typed) {
        a.findViewById(value).performClick();
        android.app.AlertDialog box = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        java.util.List<android.widget.EditText> fields = new java.util.ArrayList<>();
        collect(box.getWindow().getDecorView(), fields);
        for (int i = 0; i < typed.length; i++) fields.get(i).setText(typed[i]);
        box.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        return fields.toArray(new android.widget.EditText[0]);
    }

    private static void collect(android.view.View v, java.util.List<android.widget.EditText> out) {
        if (v instanceof android.widget.EditText) out.add((android.widget.EditText) v);
        if (v instanceof android.view.ViewGroup)
            for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) collect(((android.view.ViewGroup) v).getChildAt(i), out);
    }
}
