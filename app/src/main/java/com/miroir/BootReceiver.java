package com.miroir;

import com.miroir.core.ErrorReporter;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;

/**
 * Starts the stream again once the phone has started, if asked to.
 *
 * Android 15 forbids starting a camera or screen capture service straight from here, and a
 * camera service needs the app on screen when it starts. So Miroir opens itself, which Android
 * allows from 10 on only with "Display over other apps", or else leaves a notification to tap.
 */
public class BootReceiver extends BroadcastReceiver {

    static final String ACTION_BOOT_START = "com.miroir.BOOT_START";
    static final String CHANNEL_ID = "MiroirBoot";
    static final int NOTIFICATION_ID = 7;
    private static final long CLAIM_MS = 60_000;

    // When this receiver last opened the app: only then may it show over the lock screen
    private static volatile long openedAt;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (Light.ON || intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !"android.intent.action.QUICKBOOT_POWERON".equals(action)
            && !"com.htc.intent.action.QUICKBOOT_POWERON".equals(action)) return;
        if (!new Settings(context).getBoolean(Settings.KEY_START_ON_BOOT, false)) return;
        if (MiroirService.isStreamActive()) return;
        if (canOpenItself(context)) {
            openedAt = SystemClock.elapsedRealtime();
            context.startActivity(new Intent(context, MainActivity.class).setAction(ACTION_BOOT_START)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } else {
            notifyReady(context);
        }
    }

    /** Below Android 10 apps may open from the background; from 10 on only with the overlay permission. */
    static boolean canOpenItself(Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || android.provider.Settings.canDrawOverlays(context);
    }

    /** True once, shortly after this receiver opened the app at boot. */
    static boolean claim() {
        long at = openedAt;
        openedAt = 0;
        return at != 0 && SystemClock.elapsedRealtime() - at < CLAIM_MS;
    }

    static void notifyReady(Context context) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                context.getString(R.string.boot_channel), NotificationManager.IMPORTANCE_HIGH));
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent open = PendingIntent.getActivity(context, 0,
            new Intent(context, MainActivity.class).setAction(ACTION_BOOT_START), flags);
        try {
            nm.notify(NOTIFICATION_ID, new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.boot_notif_title))
                .setContentText(context.getString(R.string.boot_notif_text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build());
        } catch (SecurityException e) {
            // Notifications turned off for Miroir (Android 13+): nothing more can be done from here
            ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "Couldn't show the start notification: " + e.getMessage());
        }
    }
}
