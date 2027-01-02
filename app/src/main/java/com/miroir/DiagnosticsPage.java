package com.miroir;


import com.miroir.core.ErrorReporter;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.text.style.ForegroundColorSpan;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The Diagnostics page: the sound and picture sync test, the last minute, who watches and what happened. */
final class DiagnosticsPage {
    interface Host {
        boolean streaming();
        /** Sound is on and this Android can record it */
        boolean sound();
        int color(int attr);
        /** The summary may have changed */
        void changed();
    }

    static final int SLOTS = 60;

    private final MainActivity activity;
    private final Host host;
    private final SyncTest sync;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final View section, button, smooth;
    private final TextView hint, smoothHint, fpsText, dataText, viewersText;
    private final Spark fps, data;
    private final LinearLayout events;
    private final List<Float> fpsSeen = new ArrayList<>(), dataSeen = new ArrayList<>();
    private int lastFrames = -1;
    private long lastBytes = -1;
    private String lastSummary = "";
    private long lastEvent = -1;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            sample();
            if (section.isShown()) show();
            String s = summary();
            if (!s.equals(lastSummary)) { lastSummary = s; host.changed(); }
            if (running) main.postDelayed(this, 1000);
        }
    };

    DiagnosticsPage(MainActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        sync = new SyncTest(activity);
        section = activity.findViewById(R.id.section_diagnostics);
        button = activity.findViewById(R.id.btn_sync_test);
        hint = activity.findViewById(R.id.tv_sync_test_needs);
        smooth = activity.findViewById(R.id.btn_smooth_test);
        smoothHint = activity.findViewById(R.id.tv_smooth_test_needs);
        fpsText = activity.findViewById(R.id.tv_diag_fps);
        dataText = activity.findViewById(R.id.tv_diag_data);
        viewersText = activity.findViewById(R.id.tv_diag_viewers);
        fps = activity.findViewById(R.id.spark_fps);
        data = activity.findViewById(R.id.spark_data);
        events = activity.findViewById(R.id.list_diag_events);
        fps.setColor(host.color(R.attr.appPrimary));
        data.setColor(host.color(R.attr.appGood));
        setUpHold(button);
        smooth.setOnClickListener(v -> {
            com.miroir.core.Health h = com.miroir.core.Modules.first(com.miroir.core.Health.class);
            Intent i = h == null ? null : h.smoothTest(activity, activity.getString(R.string.smooth_test_label));
            if (i != null) activity.startActivity(i);
        });
        activity.findViewById(R.id.btn_diag_share).setOnClickListener(v -> share());
        shown(true);
    }

    private boolean running;

    /** Samples each second while the app is on screen; nobody sees them otherwise. */
    void shown(boolean on) {
        if (on == running) return;
        running = on;
        main.removeCallbacks(tick);
        if (on) main.post(tick);
    }

    void destroy() {
        main.removeCallbacksAndMessages(null);
        sync.stop();
    }

    /** The sync test only makes sense while streaming with sound, the moving pattern while streaming */
    void refresh() {
        boolean can = host.streaming() && host.sound();
        button.setEnabled(can);
        button.setAlpha(can ? 1f : 0.45f);
        hint.setVisibility(can ? View.GONE : View.VISIBLE);
        if (!can) sync.stop();
        boolean live = host.streaming();
        smooth.setEnabled(live);
        smooth.setAlpha(live ? 1f : 0.45f);
        smoothHint.setVisibility(live ? View.GONE : View.VISIBLE);
    }

    /** Such as "2 people watching, 1 warning". */
    String summary() {
        String s = MiroirService.viewerText(activity.getResources(), MiroirService.viewers());
        int warnings = 0;
        for (ErrorReporter.AppError e : ErrorReporter.get().getRecentErrors()) {
            if (e.level != ErrorReporter.Level.INFO) warnings++;
        }
        if (warnings > 0) s = activity.getString(R.string.summary_pair, s,
            activity.getResources().getQuantityString(R.plurals.diag_warnings, warnings, warnings));
        return s.substring(0, 1).toUpperCase(Locale.getDefault()) + s.substring(1);
    }

    private void sample() {
        if (!host.streaming()) {
            lastFrames = -1;
            lastBytes = -1;
            return;
        }
        int frames = MiroirService.framesEncoded();
        long bytes = MiroirService.bytesSent.get();
        if (lastFrames >= 0) {
            add(fpsSeen, Math.max(0, frames - lastFrames));
            add(dataSeen, Math.max(0, bytes - lastBytes) * 8 / 1e6f);
        }
        lastFrames = frames;
        lastBytes = bytes;
    }

    private static void add(List<Float> list, float v) {
        list.add(v);
        while (list.size() > SLOTS) list.remove(0);
    }

    private static float[] array(List<Float> list) {
        float[] a = new float[list.size()];
        for (int i = 0; i < a.length; i++) a[i] = list.get(i);
        return a;
    }

    private void show() {
        refresh();
        float f = fpsSeen.isEmpty() ? 0 : fpsSeen.get(fpsSeen.size() - 1);
        float d = dataSeen.isEmpty() ? 0 : dataSeen.get(dataSeen.size() - 1);
        setIfChanged(fpsText, activity.getString(R.string.diag_fps, String.format(Locale.getDefault(), "%.0f", f)));
        setIfChanged(dataText, activity.getString(R.string.diag_data, String.format(Locale.getDefault(), "%.1f", d)));
        fps.setValues(array(fpsSeen), SLOTS);
        data.setValues(array(dataSeen), SLOTS);
        showViewers();
        showEvents();
    }

    private void showViewers() {
        List<Viewers.Entry> list = Viewers.list();
        StringBuilder sb = new StringBuilder();
        for (Viewers.Entry e : list) {
            if (sb.length() > 0) sb.append('\n');
            String where = e.via != null ? activity.getString(R.string.viewer_via, e.address, e.via) : e.address;
            sb.append(e.device).append(": ").append(activity.getString(R.string.summary_pair,
                activity.getString(R.string.summary_pair, where, e.format), DateUtils.formatElapsedTime(e.seconds())));
        }
        for (com.miroir.core.TvTarget t : MiroirService.tvTargets()) {
            for (com.miroir.core.TvLink l : t.playing()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(l.name()).append(": ").append(t.title(activity));
            }
        }
        // A push (RTMP, WHIP) is no viewer: its state, as on its page
        for (com.miroir.core.Push p : MiroirService.pushTargets()) {
            if (p.state() == com.miroir.core.Push.State.OFF) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(p.title(activity)).append(": ").append(activity.pushStateText(p));
        }
        setIfChanged(viewersText, sb.length() > 0 ? sb.toString() : activity.getString(R.string.viewers_none));
    }

    /** Newest first, each with a dot in its level's colour */
    private void showEvents() {
        List<ErrorReporter.AppError> all = ErrorReporter.get().getRecentErrors();
        long newest = all.isEmpty() ? 0 : all.get(all.size() - 1).timestamp + all.size();
        if (newest == lastEvent) return;
        lastEvent = newest;
        events.removeAllViews();
        if (all.isEmpty()) {
            TextView none = row();
            none.setText(R.string.diag_no_events);
            events.addView(none);
            return;
        }
        java.text.DateFormat time = DateFormat.getTimeFormat(activity);
        for (int i = all.size() - 1; i >= 0; i--) {
            ErrorReporter.AppError e = all.get(i);
            SpannableStringBuilder t = new SpannableStringBuilder("● ");
            int color = e.level == ErrorReporter.Level.INFO ? host.color(R.attr.appTextHint)
                : e.level == ErrorReporter.Level.WARNING ? 0xFFF5A524 : host.color(R.attr.appBad);
            t.setSpan(new ForegroundColorSpan(color), 0, 1, 0);
            t.append(time.format(new java.util.Date(e.timestamp))).append("  ").append(e.source.label).append(": ").append(e.message);
            TextView v = row();
            v.setText(t);
            events.addView(v);
        }
    }

    private TextView row() {
        TextView v = new TextView(activity);
        v.setTextColor(host.color(R.attr.appTextMuted));
        v.setTextSize(13);
        int pad = Math.round(4 * activity.getResources().getDisplayMetrics().density);
        v.setPadding(0, pad, 0, pad);
        return v;
    }

    private static void setIfChanged(TextView v, String s) {
        if (!s.contentEquals(v.getText())) v.setText(s);
    }

    /** The events as text, with the app and device, to send with a bug report */
    private void share() {
        StringBuilder sb = new StringBuilder("Miroir ").append(BuildConfig.VERSION_NAME).append(", ")
            .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(", Android ").append(Build.VERSION.RELEASE).append('\n');
        java.text.DateFormat time = new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT);
        for (ErrorReporter.AppError e : ErrorReporter.get().getRecentErrors()) {
            sb.append(time.format(new java.util.Date(e.timestamp))).append(' ').append(e.level).append(' ')
                .append(e.source.label).append(": ").append(e.message);
            if (e.detail != null && !e.detail.isEmpty()) sb.append("\n    ").append(e.detail.replace("\n", "\n    "));
            sb.append('\n');
        }
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Miroir diagnostics").putExtra(Intent.EXTRA_TEXT, sb.toString());
        try {
            activity.startActivity(Intent.createChooser(send, activity.getString(R.string.share)));
        } catch (android.content.ActivityNotFoundException ignored) {
        }
    }

    /** Held: the test runs. A press from a remote or TalkBack, with no touch, runs ten seconds. */
    @SuppressLint("ClickableViewAccessibility")
    private void setUpHold(View b) {
        Runnable stop = sync::stop;
        b.setOnTouchListener((v, e) -> {
            if (!v.isEnabled()) return false;
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                v.setPressed(true); v.removeCallbacks(stop); sync.start();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                v.setPressed(false);
                // A quick tap still gets its first beep and number
                v.postDelayed(stop, Math.max(0, 1200 - (e.getEventTime() - e.getDownTime())));
            }
            return true;
        });
        b.setOnKeyListener((v, code, e) -> {
            if (code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN) { v.removeCallbacks(stop); sync.start(); } else sync.stop();
            return true;
        });
        b.setOnClickListener(v -> {
            sync.start();
            v.removeCallbacks(stop);
            v.postDelayed(stop, 10_000);
        });
    }
}
