package com.miroir;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.pm.PackageManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;

import static org.robolectric.Shadows.shadowOf;

/** Miroir on Android TV: a 1080p TV is 960x540 dp, the size of a landscape phone, but works with a remote. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w960dp-h540dp-land-television-xhdpi")
public class TvTest {

    private MainActivity open() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        ShadowLooper.idleMainLooper();
        return a;
    }

    @Test
    public void startHasTheFocusWhenTheAppOpens() {
        assertTrue(open().findViewById(R.id.btn_toggle).isFocused());
    }

    @Test
    public void upFromStartIsTheSettingsAndDownComesBack() {
        MainActivity a = open();
        assertEquals(R.id.btn_settings, a.findViewById(R.id.btn_toggle).getNextFocusUpId());
        assertEquals(R.id.btn_toggle, a.findViewById(R.id.btn_settings).getNextFocusDownId());
    }

    @Test
    public void thePresetsAreThreeAcrossInTwoRows() {
        MainActivity a = open();
        LinearLayout first = a.findViewById(R.id.row_presets_1), last = a.findViewById(R.id.row_presets_3);
        assertEquals(3, first.getChildCount());
        assertEquals(3, last.getChildCount());
        assertEquals(View.GONE, a.findViewById(R.id.row_presets_2).getVisibility());
    }

    @Test
    public void shareAndCopyAreLeftOut() {
        assertEquals(View.GONE, open().findViewById(R.id.row_url_actions).getVisibility());
    }

    @Test
    public void theWordsAreForATv() {
        MainActivity a = open();
        assertEquals("Ready to share the TV", a.getString(R.string.ready_title));
        assertEquals("Let viewers control this TV", a.getString(R.string.control_switch));
        assertEquals("Control the TV", a.getString(R.string.viewer_control));
    }

    @Test
    public void everyControlShowsWhenItHasTheFocus() {
        MainActivity a = open();
        List<String> without = new ArrayList<>();
        rings(a.findViewById(R.id.layout_root), without);
        assertTrue("No focus ring: " + without, without.isEmpty());
    }

    private static void rings(View v, List<String> without) {
        if (v.isFocusable() && !(v instanceof ScrollView) && v.getForeground() == null) {
            without.add(v.getId() == View.NO_ID ? v.getClass().getSimpleName() : v.getResources().getResourceEntryName(v.getId()));
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) rings(g.getChildAt(i), without);
        }
    }

    @Test
    public void followingTheSystemMeansDark() {
        MainActivity a = open();
        android.util.TypedValue t = new android.util.TypedValue();
        a.getTheme().resolveAttribute(R.attr.appBackground, t, true);
        assertEquals(0xff0a0a0f, t.data);
    }

    @Test
    public void withoutACameraThereIsNothingToSetUp() {
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, false);
        MainActivity a = open();
        assertEquals(View.GONE, a.findViewById(R.id.btn_source_camera).getVisibility());
        // The picture's None stays a choice
        assertEquals(View.VISIBLE, a.findViewById(R.id.btn_source_none).getVisibility());
    }

    /** The same screen on a phone held sideways keeps everything as it was. */
    @Test
    @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    public void aLandscapePhoneIsUnchanged() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertEquals(View.VISIBLE, a.findViewById(R.id.row_url_actions).getVisibility());
        assertEquals(View.VISIBLE, a.findViewById(R.id.row_presets_2).getVisibility());
        assertNotNull(a.findViewById(R.id.btn_toggle));
        assertEquals("Ready to share the screen", a.getString(R.string.ready_title));
        assertTrue(a.findViewById(R.id.btn_toggle).getForeground() == null);
    }
}
