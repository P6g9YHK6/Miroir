package com.miroir;

import com.miroir.control.WirelessDebugging;
import com.miroir.core.RemoteControl;
import com.miroir.core.ErrorReporter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;
import androidx.core.app.RemoteInput;
import androidx.core.app.ServiceCompat;

import java.net.InetAddress;

import io.github.muntashirakon.adb.android.AdbMdns;

/**
 * Asks for the wireless debugging pairing code in a notification: Android cancels pairing as soon
 * as its code window is left, so it can't be typed in the app.
 */
public class PairingService extends Service {

    static final String ACTION_START = "com.miroir.PAIR_START";
    private static final String ACTION_CODE = "com.miroir.PAIR_CODE", ACTION_CANCEL = "com.miroir.PAIR_CANCEL";
    private static final String CHANNEL = "WirelessSetup", KEY_CODE = "code";
    private static final int ID = 3;

    private final Handler main = new Handler(Looper.getMainLooper());
    private AdbMdns finder;
    private String host;
    private int port = -1;
    private boolean pairing;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(
                CHANNEL, getString(R.string.setup_title), NotificationManager.IMPORTANCE_HIGH));
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_START.equals(action)) {
            // Android gives this kind of service three minutes
            ServiceCompat.startForeground(this, ID, waiting(),
                Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE : 0);
            if (finder == null) {
                finder = new AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING, (address, p) -> main.post(() -> found(address, p)));
                finder.start();
            }
        } else if (ACTION_CODE.equals(action) && finder != null) {
            Bundle typed = RemoteInput.getResultsFromIntent(intent);
            CharSequence code = typed != null ? typed.getCharSequence(KEY_CODE) : null;
            pair(code != null ? code.toString().replaceAll("\\D", "") : "");
        } else {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void found(InetAddress address, int p) {
        if (finder == null || pairing) return;
        boolean known = port > 0;
        port = address != null ? p : -1;
        host = address != null ? address.getHostAddress() : null;
        if (port > 0 || known) show(port > 0 ? ask(R.string.pair_enter) : waiting());
    }

    private void pair(String code) {
        if (pairing) return;
        if (port <= 0 || code.length() != 6) { show(port > 0 ? ask(R.string.pair_enter) : waiting()); return; }
        pairing = true;
        show(base(R.string.pair_working).setProgress(0, 0, true).build());
        String h = host;
        int p = port;
        new Thread(() -> {
            boolean ok = false;
            try {
                WirelessDebugging.pair(this, h, p, code);
                ok = true;
            } catch (Exception e) {
                ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "Pairing failed: " + e);
            }
            boolean done = ok;
            main.post(() -> {
                pairing = false;
                if (finder == null) return;
                if (done) finish(R.string.pair_done);
                // The same window may still take another try
                else show(ask(R.string.pair_failed));
            });
        }, "Pairing").start();
    }

    private void finish(int text) {
        stopForeground(true);
        stopSelf();
        show(base(text).setOngoing(false).setAutoCancel(true).setContentIntent(PendingIntent.getActivity(this, 3,
            new Intent(this, ControlSetupActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)).build());
    }

    @Override
    public void onTimeout(int startId) { finish(R.string.pair_timeout); }

    @Override
    public void onDestroy() {
        if (finder != null) { finder.stop(); finder = null; }
        super.onDestroy();
    }

    private void show(Notification n) {
        try { getSystemService(NotificationManager.class).notify(ID, n); } catch (RuntimeException ignored) {}
    }

    private NotificationCompat.Builder base(int text) {
        return new NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(getString(R.string.setup_title))
            .setContentText(getString(text))
            .setStyle(new NotificationCompat.BigTextStyle().bigText(getString(text)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true);
    }

    private PendingIntent self(String action, int flags) {
        return PendingIntent.getService(this, 3, new Intent(this, PairingService.class).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT | flags);
    }

    private Notification waiting() {
        return base(R.string.pair_waiting).setOnlyAlertOnce(true)
            .addAction(0, getString(android.R.string.cancel), self(ACTION_CANCEL, PendingIntent.FLAG_IMMUTABLE)).build();
    }

    private Notification ask(int text) {
        // Android writes the typed code into this one, so it has to be changeable
        int mutable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0;
        return base(text).addAction(new NotificationCompat.Action.Builder(0, getString(R.string.pair_send), self(ACTION_CODE, mutable))
            .addRemoteInput(new RemoteInput.Builder(KEY_CODE).setLabel(getString(R.string.pair_code)).build()).build()).build();
    }

    static void start(Context c) {
        androidx.core.content.ContextCompat.startForegroundService(c, new Intent(c, PairingService.class).setAction(ACTION_START));
    }
}
