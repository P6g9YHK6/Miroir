package com.miroir;

import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w411dp-h891dp")
public class AdaptiveLayoutTest {

    private static void resize(MainActivity activity, int w, int h) {
        Configuration c = new Configuration(activity.getResources().getConfiguration());
        c.screenWidthDp = w;
        c.screenHeightDp = h;
        activity.onConfigurationChanged(c);
    }

    private static Object parentOf(MainActivity a, int id) { return a.findViewById(id).getParent(); }

    private static int visibility(MainActivity a, int id) { return a.findViewById(id).getVisibility(); }

    private static String text(MainActivity a, int id) { return ((TextView) a.findViewById(id)).getText().toString(); }

    private static void back(MainActivity a) { a.getOnBackPressedDispatcher().onBackPressed(); }

    @Test
    public void picksTheFormatFromTheWindowSize() {
        assertEquals(AdaptiveLayout.Format.PORTRAIT, AdaptiveLayout.formatFor(411, 891));
        assertEquals(AdaptiveLayout.Format.LANDSCAPE, AdaptiveLayout.formatFor(891, 411));
        assertEquals(AdaptiveLayout.Format.TABLET, AdaptiveLayout.formatFor(800, 1280));
        assertEquals(AdaptiveLayout.Format.TABLET, AdaptiveLayout.formatFor(1280, 800));
        // Small split screen windows are wider than tall, but too narrow for two panes
        assertEquals(AdaptiveLayout.Format.PORTRAIT, AdaptiveLayout.formatFor(411, 380));
    }

    @Test
    public void movesTheSameViewsBetweenFormatsAndBack() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        View toggle = a.findViewById(R.id.btn_toggle), picture = a.findViewById(R.id.section_picture);
        ((EditText) a.findViewById(R.id.edit_port)).setText("90");

        assertSame(a.findViewById(R.id.layout_settings), parentOf(a, R.id.block_stream));
        assertSame(a.findViewById(R.id.pane_main), parentOf(a, R.id.block_actions));
        assertEquals(View.GONE, visibility(a, R.id.pane_stream));

        resize(a, 891, 411);
        assertSame(a.findViewById(R.id.slot_stream), parentOf(a, R.id.block_stream));
        assertSame(a.findViewById(R.id.pane_stream), parentOf(a, R.id.block_actions));
        // Little height: the address goes beside its code, in the wide pane
        assertSame(a.findViewById(R.id.page_home), parentOf(a, R.id.card_stream));
        assertEquals(View.GONE, visibility(a, R.id.column_end));

        resize(a, 1280, 800);
        assertSame(a.findViewById(R.id.block_stream), parentOf(a, R.id.card_stream));
        assertSame(a.findViewById(R.id.column_start), parentOf(a, R.id.section_picture));
        assertSame(a.findViewById(R.id.column_end), parentOf(a, R.id.group_people));
        assertSame(a.findViewById(R.id.column_end), parentOf(a, R.id.group_toggles));
        assertEquals(View.VISIBLE, visibility(a, R.id.section_picture));
        assertEquals(View.VISIBLE, visibility(a, R.id.page_settings));
        assertEquals(View.GONE, visibility(a, R.id.header_picture));

        resize(a, 800, 1280);
        assertEquals(View.GONE, visibility(a, R.id.column_end));
        assertSame(a.findViewById(R.id.slot_detail), parentOf(a, R.id.section_picture));

        resize(a, 411, 891);
        assertSame(a.findViewById(R.id.layout_settings), parentOf(a, R.id.block_stream));
        android.view.ViewGroup column = a.findViewById(R.id.column_start);
        assertEquals(R.id.group_media, column.getChildAt(0).getId());
        assertEquals(R.id.group_people, column.getChildAt(1).getId());
        android.view.ViewGroup settings = a.findViewById(R.id.page_settings);
        int[] order = {R.id.bar_settings, -1, R.id.group_system, R.id.group_toggles, R.id.row_footer};
        for (int i = 0; i < order.length; i++) if (order[i] != -1) assertEquals(order[i], settings.getChildAt(i).getId());
        assertSame(toggle, a.findViewById(R.id.btn_toggle));
        assertSame(picture, a.findViewById(R.id.section_picture));
        assertEquals("90", ((EditText) a.findViewById(R.id.edit_port)).getText().toString());
        controller.destroy();
    }

    @Test
    public void phonesShowOnePageAtATimeAndBackGoesUp() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        assertEquals(View.VISIBLE, visibility(a, R.id.page_home));
        assertEquals(View.GONE, visibility(a, R.id.page_settings));
        assertEquals(View.GONE, visibility(a, R.id.page_detail));

        a.findViewById(R.id.btn_settings).performClick();
        assertEquals(View.GONE, visibility(a, R.id.page_home));
        assertEquals(View.VISIBLE, visibility(a, R.id.page_settings));
        assertEquals("the start button stays on the start page", View.GONE, visibility(a, R.id.block_actions));

        a.findViewById(R.id.header_sound).performClick();
        assertEquals(View.VISIBLE, visibility(a, R.id.page_detail));
        assertEquals(View.VISIBLE, visibility(a, R.id.section_sound));
        assertEquals(View.GONE, visibility(a, R.id.section_picture));
        assertEquals("Sound", text(a, R.id.tv_detail_title));

        // Picking a theme recreates the screen: the page stays open
        Bundle saved = new Bundle();
        controller.saveInstanceState(saved);
        controller.destroy();
        controller = Robolectric.buildActivity(MainActivity.class).create(saved).start().resume();
        a = controller.get();
        assertEquals(View.VISIBLE, visibility(a, R.id.section_sound));

        back(a);
        assertEquals(View.VISIBLE, visibility(a, R.id.page_settings));
        back(a);
        assertEquals(View.VISIBLE, visibility(a, R.id.page_home));
        assertEquals(View.VISIBLE, visibility(a, R.id.block_actions));

        // Opened from the start page, a section goes back there
        a.findViewById(R.id.row_home_control).performClick();
        assertEquals(View.VISIBLE, visibility(a, R.id.section_control));
        back(a);
        assertEquals(View.VISIBLE, visibility(a, R.id.page_home));
        controller.destroy();
    }

    @Test
    public void tabletsShowTheSettingsBesideTheStartPage() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        a.findViewById(R.id.btn_settings).performClick();
        resize(a, 1280, 800);
        assertEquals(View.GONE, visibility(a, R.id.btn_settings));
        assertEquals(View.GONE, visibility(a, R.id.bar_settings));
        assertEquals(View.VISIBLE, visibility(a, R.id.page_home));
        assertEquals(View.VISIBLE, visibility(a, R.id.page_settings));

        a.findViewById(R.id.header_network).performClick();
        assertEquals(View.VISIBLE, visibility(a, R.id.section_network));
        assertEquals(View.GONE, visibility(a, R.id.page_settings));
        assertEquals("the stream stays beside", View.VISIBLE, visibility(a, R.id.block_actions));
        back(a);
        assertEquals(View.VISIBLE, visibility(a, R.id.page_home));
        assertEquals(View.VISIBLE, visibility(a, R.id.section_picture));
        controller.destroy();
    }

    /** Views keep the pixel sizes they were made with, so a new density needs new views. */
    @Test
    public void densityChangesRecreateTheScreen() throws Exception {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        int handled = app.getPackageManager().getActivityInfo(
            new android.content.ComponentName(app, MainActivity.class), 0).configChanges;
        assertEquals(0, handled & android.content.pm.ActivityInfo.CONFIG_DENSITY);
        assertNotEquals(0, handled & android.content.pm.ActivityInfo.CONFIG_ORIENTATION);
    }

    @Test
    public void summariesFollowTheSettings() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        assertEquals("100%, 24 fps", text(a, R.id.summary_picture));
        a.findViewById(R.id.btn_preset_presentation).performClick();
        assertEquals("75%, 15 fps", text(a, R.id.summary_picture));
        a.findViewById(R.id.btn_unit_px).performClick();
        assertEquals("in pixels, the size kept from before", "720p, 15 fps", text(a, R.id.summary_picture));
        a.findViewById(R.id.btn_preset_gaming).performClick();
        assertEquals("100%, 60 fps", text(a, R.id.summary_picture));
        assertEquals("PCM", text(a, R.id.summary_sound));
        a.findViewById(R.id.switch_audio).performClick();
        assertNotEquals("PCM", text(a, R.id.summary_sound));
        assertEquals("Port 8080, miroir.local", text(a, R.id.summary_network));
        a.findViewById(R.id.switch_https).performClick();
        assertEquals("Port 8080, HTTPS, miroir.local", text(a, R.id.summary_network));
        assertEquals("On, Anyone on this Wi-Fi", text(a, R.id.summary_browsers));
        assertEquals("Off", text(a, R.id.summary_rtsp));
        a.findViewById(R.id.switch_control).performClick();
        assertEquals("On, Anyone on this Wi-Fi, Remote control", text(a, R.id.summary_browsers));
        assertEquals("Ask me each time", text(a, R.id.tv_home_control));
        assertEquals(a.getString(R.string.theme_system), text(a, R.id.summary_theme));
        controller.destroy();
    }

    /** A target's page is reached through the list, and Back goes up the same way; Who can watch follows. */
    @Test
    public void targetPagesGoBackToTheListAndShareWhoCanWatch() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        a.findViewById(R.id.btn_settings).performClick();
        a.findViewById(R.id.header_targets).performClick();
        assertEquals(View.VISIBLE, visibility(a, R.id.section_targets));
        a.findViewById(R.id.row_target_rtsp).performClick();
        assertEquals(View.VISIBLE, visibility(a, R.id.section_rtsp));
        assertEquals("RTSP for NVRs", text(a, R.id.tv_detail_title));
        assertSame(a.findViewById(R.id.slot_who_rtsp), parentOf(a, R.id.section_access));

        // Kept across a theme change, trail included
        Bundle saved = new Bundle();
        controller.saveInstanceState(saved);
        controller.destroy();
        controller = Robolectric.buildActivity(MainActivity.class).create(saved).start().resume();
        a = controller.get();
        assertEquals(View.VISIBLE, visibility(a, R.id.section_rtsp));
        back(a);
        assertEquals(View.VISIBLE, visibility(a, R.id.section_targets));
        a.findViewById(R.id.row_target_browsers).performClick();
        assertSame(a.findViewById(R.id.slot_who_browsers), parentOf(a, R.id.section_access));
        back(a);
        back(a);
        assertEquals(View.VISIBLE, visibility(a, R.id.page_settings));
        back(a);
        assertEquals(View.VISIBLE, visibility(a, R.id.page_home));
        controller.destroy();
    }

    @Test
    public void presetCardsShowWhatTheySetAndWhichIsPicked() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        View gaming = a.findViewById(R.id.btn_preset_gaming), saveData = a.findViewById(R.id.btn_preset_low_bandwidth);
        assertEquals("100%, 60 fps", ((TextView) gaming.findViewById(R.id.preset_spec)).getText().toString());
        assertEquals("50%, 10 fps, muted", ((TextView) saveData.findViewById(R.id.preset_spec)).getText().toString());
        assertEquals("Save data", ((TextView) saveData.findViewById(R.id.preset_name)).getText().toString());

        gaming.performClick();
        assertTrue(gaming.isSelected());
        assertFalse(saveData.isSelected());
        MainActivityBindingTest.slide(a.findViewById(R.id.bar_fps), 5);
        assertFalse("changed by hand, it's no preset any more", gaming.isSelected());
        MainActivityBindingTest.slide(a.findViewById(R.id.bar_fps), 60);
        assertTrue(gaming.isSelected());
        a.findViewById(R.id.btn_unit_px).performClick();
        assertFalse("a size in pixels is no preset either", gaming.isSelected());
        controller.destroy();
    }

    /** Letting anyone control the phone without a PIN asks once, and Cancel doesn't ask again. */
    @Test
    public void openControlIsAskedOnce() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        a.findViewById(R.id.switch_control).performClick();
        org.robolectric.shadows.ShadowDialog.reset();
        a.findViewById(R.id.radio_control_anyone).performClick();
        assertEquals(1, org.robolectric.shadows.ShadowDialog.getShownDialogs().size());
        android.app.AlertDialog asked = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        asked.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick();
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertEquals(1, org.robolectric.shadows.ShadowDialog.getShownDialogs().size());
        assertEquals(R.id.radio_control_ask, ((RadioGroup) a.findViewById(R.id.group_control)).getCheckedRadioButtonId());
        assertEquals("Ask me each time", text(a, R.id.tv_home_control));

        // Set from code too, such as coming back to the screen
        controller.pause().resume();
        a.findViewById(R.id.radio_control_anyone).performClick();
        assertEquals(2, org.robolectric.shadows.ShadowDialog.getShownDialogs().size());
        ((android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog())
            .getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        controller.pause().resume();
        assertEquals(2, org.robolectric.shadows.ShadowDialog.getShownDialogs().size());
        assertEquals("Anyone watching", text(a, R.id.tv_home_control));
        controller.destroy();
    }

    /** Just after an update, Android hasn't connected accessibility again yet: it's on all the same. */
    @Test
    public void accessibilityTurnedOnCountsBeforeItConnects() {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        android.provider.Settings.Secure.putString(app.getContentResolver(),
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            "com.example/.Other:" + new android.content.ComponentName(app, AccessibilityInput.class).flattenToString());
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        org.robolectric.shadows.ShadowDialog.reset();
        a.findViewById(R.id.switch_control).performClick();
        assertEquals("nothing to set up", 0, org.robolectric.shadows.ShadowDialog.getShownDialogs().size());
        assertEquals(View.VISIBLE, visibility(a, R.id.iv_accessibility_on));
        assertEquals(View.GONE, visibility(a, R.id.btn_accessibility));
        controller.destroy();
        android.provider.Settings.Secure.putString(app.getContentResolver(),
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "");
    }

    @Test
    public void startPageWarnsWhenAnyoneCanWatch() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        assertEquals("Anyone on this Wi-Fi can watch", text(a, R.id.tv_home_access));
        assertEquals(View.VISIBLE, visibility(a, R.id.btn_add_pin));

        a.findViewById(R.id.btn_add_pin).performClick();
        assertEquals(R.id.radio_auth_pin, ((RadioGroup) a.findViewById(R.id.group_auth)).getCheckedRadioButtonId());
        assertEquals("People with the PIN", text(a, R.id.tv_home_access));
        assertEquals(View.GONE, visibility(a, R.id.btn_add_pin));
        assertEquals("PIN", new Settings(a).getString(Settings.KEY_AUTH_MODE, null));

        a.findViewById(R.id.radio_auth_none).performClick();
        assertEquals(View.VISIBLE, visibility(a, R.id.btn_add_pin));
        assertEquals("no empty card under the choices", View.GONE, visibility(a, R.id.card_pin));
        controller.destroy();
    }
}
