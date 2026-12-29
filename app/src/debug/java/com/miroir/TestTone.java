package com.miroir;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Debug builds only: beeps for the device tests to capture, as emulators have no player.
 * adb shell am broadcast -n com.miroir.debug/com.miroir.TestTone --ei seconds 10
 */
public final class TestTone extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        int seconds = Math.max(1, Math.min(60, intent.getIntExtra("seconds", 10)));
        PendingResult done = goAsync();
        new Thread(() -> {
            try { play(seconds); } finally { done.finish(); }
        }, "TestTone").start();
    }

    private static void play(int seconds) { Tone.play(seconds); }
}
