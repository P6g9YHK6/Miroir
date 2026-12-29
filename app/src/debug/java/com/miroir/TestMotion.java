package com.miroir;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Debug builds only: motion starts or ends as if the detector saw it, for the NVR check.
 * adb shell am broadcast -n com.miroir.debug/com.miroir.TestMotion --ez on true
 */
public final class TestMotion extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        boolean on = intent.getBooleanExtra("on", true);
        Log.i("TestMotion", (MiroirService.testMotion(on) ? "motion " : "not streaming, no motion ") + on);
    }
}
