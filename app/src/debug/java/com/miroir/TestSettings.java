package com.miroir;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Debug builds only: hands its extras to the running service as a settings change, the way the
 * app sends them. The device test's way in where run-as can't start {@code am} (Android 11 and older).
 * adb shell am broadcast -n com.miroir.debug/com.miroir.TestSettings --ei EXTRA_PORT 8080 ...
 */
public final class TestSettings extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        Intent settings = new Intent(intent).setClass(context, MiroirService.class).setAction(MiroirService.ACTION_SETTINGS);
        context.startService(settings);
    }
}
