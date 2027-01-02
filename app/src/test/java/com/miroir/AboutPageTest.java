package com.miroir;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w411dp-h891dp")
public class AboutPageTest {

    @Test
    public void theSmallVersionsOpenAbout() {
        for (int id : new int[]{R.id.tv_version_home, R.id.tv_version_footer}) {
            ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
            MainActivity a = c.get();
            assertEquals(View.GONE, a.findViewById(R.id.section_about).getVisibility());
            a.findViewById(id).performClick();
            assertEquals(View.VISIBLE, a.findViewById(R.id.section_about).getVisibility());
            assertEquals(View.VISIBLE, a.findViewById(R.id.page_detail).getVisibility());
            c.destroy();
        }
    }

    @Test
    public void listsMiroirThenEveryLibrary() {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        ViewGroup list = c.get().findViewById(R.id.list_about_licenses);
        assertEquals(Licenses.LIBRARIES.length + 1, list.getChildCount());
        assertEquals("Miroir", ((TextView) list.getChildAt(0).findViewById(R.id.tv_license_name)).getText().toString());
        c.destroy();
    }

    @Test
    public void factsKeepTheHiddenModuleHidden() {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        String facts = AboutPage.facts();
        assertTrue(facts, facts.startsWith("Miroir " + BuildConfig.VERSION_NAME));
        assertFalse(facts, facts.contains("egg"));
        c.destroy();
    }
}
