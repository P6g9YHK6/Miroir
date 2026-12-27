package com.miroir.core;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.Toast;

/** Handles the "Copy" button on error notifications. */
public class CopyErrorReceiver extends BroadcastReceiver {
    static final String EXTRA_TEXT     = "error_text";
    static final String EXTRA_NOTIF_ID = "notif_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        String text = intent.getStringExtra(EXTRA_TEXT);
        if (text == null || text.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Miroir error", text));
            // Android 13+ shows its own confirmation when something is copied
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                Toast.makeText(context, "Error copied to clipboard", Toast.LENGTH_SHORT).show();
            }
        }
        // Action buttons don't dismiss a notification on their own
        int id = intent.getIntExtra(EXTRA_NOTIF_ID, -1);
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (id != -1 && nm != null) nm.cancel(id);
    }
}
