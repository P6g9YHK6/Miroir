package com.miroir.control;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.SystemClock;

/**
 * The title of the app in front, for viewers, only with "Show the app in front to viewers" on.
 * Read through the remote control's accessibility service; empty without it.
 */
final class FrontApp {

    // Every viewer's heartbeat asks: one look per heartbeat is enough
    private static final long FRESH_MS = 1500;
    private static String last = "";
    private static long lastAt = -FRESH_MS;

    private FrontApp() {}

    static synchronized String title(Context context) {
        long now = SystemClock.uptimeMillis();
        if (now - lastAt < FRESH_MS) return last;
        lastAt = now;
        CharSequence pkg = AccessibilityInput.frontPackage();
        String title = "";
        if (pkg != null && shown(pkg.toString(), context.getPackageName())) {
            try {
                PackageManager pm = context.getPackageManager();
                title = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg.toString(), 0)));
            } catch (PackageManager.NameNotFoundException ignored) {
                // Gone already, or hidden from Miroir
            }
        }
        return last = title;
    }

    /** Miroir itself and the system's own screens (lock screen, notification shade) aren't named. */
    static boolean shown(String pkg, String self) {
        return !pkg.isEmpty() && !pkg.equals(self) && !pkg.equals("android") && !pkg.equals("com.android.systemui");
    }
}
