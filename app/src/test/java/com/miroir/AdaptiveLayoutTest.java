package com.miroir;

import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;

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
        assertSame(a.findViewById(R.id.layout_root), parentOf(a, R.id.block_actions));
        assertEquals(View.GONE, visibility(a, R.id.pane_stream));

        resize(a, 891, 411);
        assertSame(a.findViewById(R.id.slot_stream), parentOf(a, R.id.block_stream));
        assertSame(a.findViewById(R.id.pane_stream), parentOf(a, R.id.block_actions));
        assertEquals(View.GONE, visibility(a, R.id.column_end));

        resize(a, 1280, 800);
        assertSame(a.findViewById(R.id.column_start), parentOf(a, R.id.section_access));
        assertSame(a.findViewById(R.id.column_end), parentOf(a, R.id.section_control));
        assertSame(a.findViewById(R.id.column_start), parentOf(a, R.id.section_network));
        assertSame(a.findViewById(R.id.column_end), parentOf(a, R.id.section_other));
        assertEquals(View.VISIBLE, visibility(a, R.id.body_network));

        resize(a, 800, 1280);
        assertEquals(View.GONE, visibility(a, R.id.column_end));

        resize(a, 411, 891);
        assertSame(a.findViewById(R.id.layout_settings), parentOf(a, R.id.block_stream));
        int[] order = {R.id.section_picture, R.id.section_sound, R.id.section_access, R.id.section_control, R.id.section_network, R.id.section_other};
        android.view.ViewGroup column = a.findViewById(R.id.column_start);
        for (int i = 0; i < order.length; i++) assertEquals(order[i], column.getChildAt(i).getId());
        assertSame(toggle, a.findViewById(R.id.btn_toggle));
        assertSame(picture, a.findViewById(R.id.section_picture));
        assertEquals("90", ((EditText) a.findViewById(R.id.edit_port)).getText().toString());
        controller.destroy();
    }

    @Test
    public void sectionsFoldOnPhonesAndStayOpenOnTablets() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity a = controller.setup().get();
        assertEquals(View.VISIBLE, visibility(a, R.id.body_access));
        assertEquals(View.GONE, visibility(a, R.id.body_picture));
        a.findViewById(R.id.header_picture).performClick();
        a.findViewById(R.id.header_access).performClick();
        assertEquals(View.VISIBLE, visibility(a, R.id.body_picture));
        assertEquals(View.GONE, visibility(a, R.id.body_access));

        resize(a, 1280, 800);
        a.findViewById(R.id.header_access).performClick();
        assertEquals(View.VISIBLE, visibility(a, R.id.body_access));
        resize(a, 411, 891);
        assertEquals(View.GONE, visibility(a, R.id.body_access));

        // Picking a theme recreates the screen: what was open stays open
        Bundle saved = new Bundle();
        controller.saveInstanceState(saved);
        controller.destroy();
        ActivityController<MainActivity> again = Robolectric.buildActivity(MainActivity.class).create(saved);
        assertEquals(View.VISIBLE, visibility(again.get(), R.id.body_picture));
        assertEquals(View.GONE, visibility(again.get(), R.id.body_access));
        again.destroy();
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
        android.widget.TextView picture = a.findViewById(R.id.summary_picture);
        assertEquals("720p, 24 fps", picture.getText().toString());
        a.findViewById(R.id.btn_preset_gaming).performClick();
        assertEquals("1080p, 60 fps", picture.getText().toString());
        android.widget.TextView sound = a.findViewById(R.id.summary_sound);
        assertEquals("PCM", sound.getText().toString());
        a.findViewById(R.id.switch_audio).performClick();
        assertNotEquals("PCM", sound.getText().toString());
        android.widget.TextView network = a.findViewById(R.id.summary_network);
        assertEquals("8080", network.getText().toString());
        a.findViewById(R.id.switch_https).performClick();
        assertEquals("HTTPS, 8080", network.getText().toString());
        android.widget.TextView control = a.findViewById(R.id.summary_control);
        assertEquals("None", control.getText().toString());
        ((android.widget.Spinner) a.findViewById(R.id.spinner_control)).setSelection(1);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertEquals("Ask me each time", control.getText().toString());
        controller.destroy();
    }
}
