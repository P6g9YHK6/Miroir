package com.miroir;

import android.content.res.Configuration;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MainActivityBindingTest {

    @Test
    public void createBindsAllKeyViews() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        MainActivity activity = controller.create().get();

        assertNotNull(activity.findViewById(R.id.btn_toggle));
        assertNotNull(activity.findViewById(R.id.tv_url));
        assertNotNull(activity.findViewById(R.id.spinner_auth_mode));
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
        assertNotNull(activity.findViewById(R.id.spinner_auth_mode));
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
            assertEquals(controller.get().getString(R.string.status_live), status.getText().toString());
        } finally {
            active.set(null, false);
            controller.pause().stop().destroy();
        }
    }
}
