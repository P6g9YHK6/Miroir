package com.miroir.diagnostics;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * Sound and picture sync test: a beep every second (higher on 1) and a number from 1 to 9 in the
 * screen's top corner. The number changes when its beep reaches the speaker, by the track's own
 * timestamps, so on the device both go together and any gap viewers see comes from the stream.
 */
public final class SyncTest {
    static final int RATE = 48000;
    /** Each beep lasts this long, at the start of its second */
    static final int BEEP = RATE / 5;

    private final Activity activity;
    private Thread thread;
    private volatile AudioTrack track;
    private TextView counter;
    private int shown = -1;
    private final AudioTimestamp stamp = new AudioTimestamp();

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long nanos) {
            if (counter == null) return;
            long at = playing();
            int second = at < 0 ? -1 : (int) (at / RATE);
            if (second != shown) {
                shown = second;
                counter.setVisibility(second < 0 ? View.INVISIBLE : View.VISIBLE);
                if (second >= 0) counter.setText(String.valueOf(number(second)));
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    public SyncTest(Activity activity) { this.activity = activity; }

    boolean running() { return thread != null; }

    /** 1 to 9, one a second */
    static int number(int second) { return second % 9 + 1; }

    /** One second of sound: the beep, then quiet. 1 is an octave higher. */
    static short[] second(int number) {
        short[] s = new short[RATE];
        double hz = number == 1 ? 880 : 440;
        for (int i = 0; i < BEEP; i++) {
            // Short fades, so the beep starts and ends without a click
            double edge = Math.min(1, Math.min(i, BEEP - i) / (RATE / 200.0));
            s[i] = (short) (14000 * edge * Math.sin(2 * Math.PI * hz * i / RATE));
        }
        return s;
    }

    public void start() {
        if (thread != null) return;
        shown = -1;
        counter = makeCounter();
        thread = new Thread(this::play, "Sync test");
        thread.start();
        Choreographer.getInstance().postFrameCallback(frame);
    }

    public void stop() {
        Thread t = thread;
        thread = null;
        if (t != null) t.interrupt();
        Choreographer.getInstance().removeFrameCallback(frame);
        if (counter != null) ((ViewGroup) counter.getParent()).removeView(counter);
        counter = null;
    }

    /** The frame reaching the speaker now, or -1 before the first */
    private long playing() {
        AudioTrack t = track;
        if (t == null) return -1;
        try {
            if (t.getTimestamp(stamp)) {
                return stamp.framePosition + (System.nanoTime() - stamp.nanoTime) * RATE / 1_000_000_000L;
            }
            int head = t.getPlaybackHeadPosition();
            return head > 0 ? head : -1;
        } catch (IllegalStateException e) {
            return -1;
        }
    }

    private void play() {
        short[][] seconds = new short[9][];
        for (int n = 1; n <= 9; n++) seconds[n - 1] = second(n);
        AudioTrack t;
        try {
            t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(RATE / 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        } catch (RuntimeException e) {
            return;
        }
        try {
            t.play();
            track = t;
            for (int s = 0; !Thread.currentThread().isInterrupted(); s++) {
                short[] one = seconds[number(s) - 1];
                // A tenth at a time, so stopping is quick
                for (int i = 0; i < RATE && !Thread.currentThread().isInterrupted(); i += RATE / 10) {
                    t.write(one, i, RATE / 10);
                }
            }
            track = null;
            t.pause();
            t.flush();
        } catch (IllegalStateException ignored) {
            // No audio output on this device
        } finally {
            track = null;
            t.release();
        }
    }

    /** A white square with the number, in the top corner, over everything in the app */
    private TextView makeCounter() {
        float dp = activity.getResources().getDisplayMetrics().density;
        TextView v = new TextView(activity);
        v.setTextColor(Color.BLACK);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44);
        v.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        v.setGravity(Gravity.CENTER);
        v.setIncludeFontPadding(false);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        v.setVisibility(View.INVISIBLE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(14 * dp);
        bg.setStroke(Math.round(3 * dp), 0xFFE0115F);
        v.setBackground(bg);
        int size = Math.round(76 * dp);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
        FrameLayout root = activity.findViewById(android.R.id.content);
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        Insets bars = insets != null ? insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()) : Insets.NONE;
        lp.topMargin = bars.top + Math.round(12 * dp);
        lp.setMarginEnd(Math.max(bars.right, bars.left) + Math.round(12 * dp));
        v.setElevation(24 * dp);
        root.addView(v, lp);
        return v;
    }
}
