package com.miroir.diagnostics;

import android.content.Context;
import android.content.Intent;
import android.os.BatteryManager;

import org.robolectric.RuntimeEnvironment;

import com.miroir.core.Health;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DiagnosticsTest {
    private final Context c = RuntimeEnvironment.getApplication();

    /** The battery comes from the sticky broadcast, in percent of its scale, and the JSON parses. */
    @Test
    public void healthIsJsonWithTheBattery() throws Exception {
        c.sendStickyBroadcast(new Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_LEVEL, 30).putExtra(BatteryManager.EXTRA_SCALE, 60)
            .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)
            .putExtra(BatteryManager.EXTRA_TEMPERATURE, 312));
        JSONObject o = new JSONObject(new Diagnostics().json(c, null));
        assertEquals(50, o.getInt("battery"));
        assertTrue(o.getBoolean("charging"));
        assertEquals(31.2, o.getDouble("temp"), 0.001);
        assertFalse("no socket, no address", o.has("address"));
    }

    /** The app opens the smoothness test through core, named for screen readers. */
    @Test
    public void smoothTestOpensTheMovingPattern() {
        Health h = new Diagnostics();
        Intent i = h.smoothTest(c, "Smoothness");
        assertEquals(MovingPattern.class.getName(), i.getComponent().getClassName());
        assertEquals("Smoothness", i.getStringExtra(MovingPattern.EXTRA_LABEL));
    }
}
