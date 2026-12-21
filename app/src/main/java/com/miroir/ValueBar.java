package com.miroir;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;

/**
 * A setting on a bar. The ring is what's set; with auto quality on, the fill is what's used right
 * now, striped down to it from the setting, and a mark shows how low auto may go. Dragging snaps to
 * the usual values; any other is typed in.
 */
public final class ValueBar extends View {

    interface Listener { void onPicked(int value); }

    private int[] stops = {0, 100};
    private String[] labels = {"", ""};
    /** Room to place the labels while drawing, and the order to try them: the ends first. */
    private float[] from = new float[2], to = new float[2];
    private boolean[] drawn = new boolean[2];
    private int[] order = {0, 1};
    private int value, now = -1, floor = -1, dragged = -1;
    private Listener listener;

    private final float dp;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final int track, primary, muted, ring, inside;

    public ValueBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        track = color(R.attr.appSurfaceAlt);
        primary = color(R.attr.appPrimary);
        muted = color(R.attr.appTextMuted);
        ring = color(R.attr.appText);
        inside = color(R.attr.appSurface);
        text.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11, getResources().getDisplayMetrics()));
        text.setColor(muted);
        text.setTextAlign(Paint.Align.CENTER);
        setFocusable(true);
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    private int color(int attr) {
        TypedArray a = getContext().obtainStyledAttributes(new int[]{attr});
        try { return a.getColor(0, 0xff808080); } finally { a.recycle(); }
    }

    void setListener(Listener l) { listener = l; }

    /** The values a drag snaps to, from the lowest, with what's written under each ("" for none). */
    void setStops(int[] stops, String[] labels) {
        this.stops = stops;
        this.labels = labels;
        int n = stops.length;
        if (from.length != n) {
            from = new float[n];
            to = new float[n];
            drawn = new boolean[n];
            order = new int[n];
            order[0] = 0;
            if (n > 1) order[1] = n - 1;
            for (int i = 1, k = 2; i < n - 1; i++) order[k++] = i;
        }
        invalidate();
    }

    void setValue(int v) {
        if (v == value) return;
        value = v;
        invalidate();
    }

    int getValue() { return value; }

    /** What auto quality uses now and the lowest it may go, or -1 for each when it isn't on. */
    void setNow(int now, int floor) {
        if (now == this.now && floor == this.floor) return;
        this.now = now;
        this.floor = floor;
        invalidate();
    }

    // ---- Where values sit: evenly between the stops, so small values get room ----

    private float position(int v) {
        if (v <= stops[0]) return 0;
        for (int i = 0; i < stops.length - 1; i++) {
            if (v <= stops[i + 1]) return (i + (v - stops[i]) / (float) (stops[i + 1] - stops[i])) / (stops.length - 1);
        }
        return 1;
    }

    private float pad() { return 10 * dp; }

    private float x(int v) {
        float p = position(v);
        if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) p = 1 - p;
        return pad() + p * (getWidth() - 2 * pad());
    }

    private int nearest(float x) {
        float p = (x - pad()) / Math.max(1, getWidth() - 2 * pad());
        if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) p = 1 - p;
        int best = stops[0];
        for (int s : stops) if (Math.abs(position(s) - p) < Math.abs(position(best) - p)) best = s;
        return best;
    }

    /** The next stop up or down from the value, which may sit between two. */
    private int step(int direction) {
        if (direction > 0) { for (int s : stops) if (s > value) return s; return stops[stops.length - 1]; }
        for (int i = stops.length - 1; i >= 0; i--) if (stops[i] < value) return stops[i];
        return stops[0];
    }

    private void pick(int v) {
        if (v == value) return;
        value = v;
        invalidate();
        if (listener != null) listener.onPicked(v);
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SELECTED);
    }

    // ---- Drawing ----

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        Paint.FontMetrics m = text.getFontMetrics();
        // At least a finger's height
        int h = Math.round(Math.max(48 * dp, 30 * dp + (m.descent - m.ascent) + 2 * dp));
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), resolveSize(h, heightSpec));
    }

    @Override protected void onDraw(Canvas c) {
        float cy = 14 * dp, half = 3 * dp, left = pad(), right = getWidth() - pad();
        int shown = dragged >= 0 ? dragged : value;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        float start = rtl ? right : left;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(track);
        bar(c, left, right, cy, half);
        if (floor >= 0 && now >= 0) {
            paint.setColor(primary);
            paint.setAlpha(40);
            bar(c, x(Math.min(floor, shown)), x(shown), cy, half);
        }
        int filled = now >= 0 ? Math.min(now, shown) : shown;
        paint.setColor(primary);
        bar(c, start, x(filled), cy, half);
        if (now >= 0 && now < shown) {
            // Lowered by auto: stripes from where it is to the setting
            float a = Math.min(x(now), x(shown)), b = Math.max(x(now), x(shown));
            c.save();
            c.clipRect(a, cy - half, b, cy + half);
            paint.setAlpha(110);
            paint.setStrokeWidth(3 * dp);
            for (float sx = a - 2 * half; sx < b + 2 * half; sx += 7 * dp) c.drawLine(sx, cy + half, sx + 2 * half, cy - half, paint);
            c.restore();
            paint.setAlpha(255);
        }
        paint.setColor(muted);
        for (int s : stops) {
            rect.set(x(s) - dp, cy + 7 * dp, x(s) + dp, cy + 11 * dp);
            c.drawRoundRect(rect, dp, dp, paint);
        }
        if (floor >= 0 && now >= 0 && floor < shown) {
            rect.set(x(floor) - dp, cy - 8 * dp, x(floor) + dp, cy + 8 * dp);
            c.drawRect(rect, paint);
        }

        float tx = x(shown);
        if (isFocused()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * dp);
            paint.setColor(primary);
            c.drawCircle(tx, cy, 13 * dp, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(inside);
        c.drawCircle(tx, cy, 9 * dp, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3 * dp);
        paint.setColor(ring);
        c.drawCircle(tx, cy, 7.5f * dp, paint);
        paint.setStyle(Paint.Style.FILL);

        // The labels that fit, from the ends in, so the first and last always show
        float baseline = 28 * dp - text.getFontMetrics().ascent, room = 6 * dp;
        int n = stops.length;
        java.util.Arrays.fill(drawn, false);
        for (int i = 0; i < n; i++) {
            float w = labels[i] == null ? 0 : text.measureText(labels[i]);
            float lx = Math.max(w / 2, Math.min(getWidth() - w / 2, x(stops[i])));
            from[i] = lx - w / 2;
            to[i] = lx + w / 2;
        }
        for (int i : order) {
            if (labels[i] == null || labels[i].isEmpty()) continue;
            boolean fits = true;
            for (int j = 0; j < n && fits; j++) {
                if (drawn[j] && from[i] < to[j] + room && from[j] < to[i] + room) fits = false;
            }
            if (!fits) continue;
            drawn[i] = true;
            c.drawText(labels[i], (from[i] + to[i]) / 2, baseline, text);
        }
    }

    private void bar(Canvas c, float a, float b, float cy, float half) {
        if (a == b) return;
        rect.set(Math.min(a, b), cy - half, Math.max(a, b), cy + half);
        c.drawRoundRect(rect, half, half, paint);
    }

    // ---- Touch, keys and screen readers ----

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                dragged = nearest(e.getX());
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                int v = nearest(e.getX());
                if (v != dragged) { dragged = v; invalidate(); }
                return true;
            case MotionEvent.ACTION_UP:
                int picked = dragged;
                dragged = -1;
                performClick();
                if (picked >= 0) pick(picked);
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragged = -1;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    @Override public boolean performClick() { return super.performClick(); }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            boolean up = (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) != rtl;
            pick(step(up ? 1 : -1));
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override protected void onFocusChanged(boolean gained, int direction, android.graphics.Rect previous) {
        super.onFocusChanged(gained, direction, previous);
        invalidate();
    }

    @Override public CharSequence getAccessibilityClassName() { return SeekBar.class.getName(); }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
            stops[0], stops[stops.length - 1], value));
        if (isEnabled()) {
            if (value > stops[0]) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            if (value < stops[stops.length - 1]) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
        }
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        if (isEnabled()) {
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) { pick(step(1)); return true; }
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) { pick(step(-1)); return true; }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && args != null
                    && action == android.R.id.accessibilityActionSetProgress) {
                float v = args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value);
                pick(Math.max(stops[0], Math.min(stops[stops.length - 1], Math.round(v))));
                return true;
            }
        }
        return super.performAccessibilityAction(action, args);
    }
}
