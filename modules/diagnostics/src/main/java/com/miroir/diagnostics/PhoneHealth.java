package com.miroir.diagnostics;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

import java.net.Socket;
import java.util.Locale;

/**
 * The phone's battery, heat and Wi-Fi, for viewers' Diagnostics. Only sent when the settings
 * allow it: none of it is needed to watch, and it says something about the phone.
 */
public final class PhoneHealth {

    private PhoneHealth() {}

    // Every viewer's heartbeat asks: the phone's part is read once for all of them
    private static final long SHARED_MS = 1500;
    private static volatile String shared;
    private static volatile long sharedAt;

    /** As JSON. A value the phone doesn't give is left out. */
    public static String json(Context ctx, Socket socket) {
        long now = android.os.SystemClock.elapsedRealtime();
        String phone = shared;
        if (phone == null || now - sharedAt > SHARED_MS) {
            shared = phone = phone(ctx);
            sharedAt = now;
        }
        StringBuilder b = new StringBuilder(phone);
        if (socket != null && socket.getLocalAddress() != null) {
            add(b, "address", "\"" + ADDRESS_JUNK.matcher(socket.getLocalAddress().getHostAddress()).replaceAll("")
                + "\"");
            add(b, "port", String.valueOf(socket.getLocalPort()));
        }
        return b.append('}').toString();
    }

    private static final java.util.regex.Pattern ADDRESS_JUNK = java.util.regex.Pattern.compile("[^0-9A-Fa-f.:%]");

    /** Battery, heat and Wi-Fi, without the closing brace. */
    private static String phone(Context ctx) {
        StringBuilder b = new StringBuilder("{");
        try {
            // A sticky broadcast: reading it needs no receiver, and no permission
            Intent battery = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                int tenths = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (level >= 0 && scale > 0) add(b, "battery", String.valueOf(Math.round(level * 100f / scale)));
                add(b, "charging", String.valueOf(status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL));
                if (tenths != Integer.MIN_VALUE) add(b, "temp", String.format(Locale.ROOT, "%.1f", tenths / 10f));
            }
        } catch (RuntimeException ignored) {}
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) add(b, "thermal", String.valueOf(pm.getCurrentThermalStatus()));
        }
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            @SuppressWarnings("deprecation") WifiInfo info = wm != null ? wm.getConnectionInfo() : null;
            // -127 is what Android reports with no Wi-Fi
            if (info != null && info.getRssi() > -127) {
                add(b, "rssi", String.valueOf(info.getRssi()));
                if (info.getLinkSpeed() > 0) add(b, "link", String.valueOf(info.getLinkSpeed()));
            }
        } catch (RuntimeException ignored) {}
        return b.toString();
    }

    private static void add(StringBuilder b, String key, String value) {
        if (b.length() > 1) b.append(',');
        b.append('"').append(key).append("\":").append(value);
    }
}
