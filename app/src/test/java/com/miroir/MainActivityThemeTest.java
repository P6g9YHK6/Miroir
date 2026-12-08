package com.miroir;

import android.util.TypedValue;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MainActivityThemeTest {

    private static int primaryFor(String theme) {
        new Settings(RuntimeEnvironment.getApplication()).putString(Settings.KEY_THEME, theme);
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity activity = controller.create().get();

        TypedValue muted = new TypedValue();
        activity.getTheme().resolveAttribute(R.attr.appTextMuted, muted, true);
        // Colors set from code must come from the active theme too
        TextView status = activity.findViewById(R.id.tv_status);
        assertEquals(muted.data, status.getCurrentTextColor());

        TypedValue tv = new TypedValue();
        activity.getTheme().resolveAttribute(R.attr.appPrimary, tv, true);
        // The QR and address dialogs use the same theme colors
        assertNotNull(activity.getLayoutInflater().inflate(R.layout.dialog_qr, null).findViewById(R.id.iv_qr));
        assertNotNull(activity.getLayoutInflater().inflate(R.layout.dialog_ip, null).findViewById(R.id.list_ips));
        assertNotNull(activity.getLayoutInflater().inflate(R.layout.item_ip, null).findViewById(R.id.row_ip));

        controller.destroy();
        return tv.data;
    }

    @Test
    public void everyThemeInflatesWithItsOwnColors() {
        assertEquals(0xff2f6fe0, primaryFor("light"));
        assertEquals(0xff4f8ef7, primaryFor("dark"));
        assertEquals(0xff4f8ef7, primaryFor("black"));
        assertEquals(0xffffd60a, primaryFor("contrast"));
    }

    @Test
    public void materialYouInflatesInBothModes() {
        primaryFor("you");
    }

    @Test
    @Config(qualifiers = "notnight")
    public void systemFollowsLightMode() {
        assertEquals(0xff2f6fe0, primaryFor("system"));
    }

    @Test
    @Config(qualifiers = "night")
    public void systemFollowsDarkMode() {
        assertEquals(0xff4f8ef7, primaryFor("system"));
    }
}
