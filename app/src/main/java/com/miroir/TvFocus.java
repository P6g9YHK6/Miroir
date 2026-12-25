package com.miroir;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ScrollView;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;

/**
 * Makes the main screen work with a TV remote: a ring around whatever has the focus, seen from
 * across the room, Start focused when the app opens, and Left from the settings always able to
 * get back to Start and Pause.
 */
final class TvFocus {

    private TvFocus() {}

    static void setUp(Activity a) {
        View root = a.findViewById(R.id.layout_root);
        ring(root);
        // Views shown later, such as a section's rows, get their ring as they appear
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> ring(root));
        // Up from Start and Pause reaches the settings, which sit above them, and Down comes back
        for (int id : new int[]{R.id.btn_toggle, R.id.btn_pause}) a.findViewById(id).setNextFocusUpId(R.id.btn_settings);
        a.findViewById(R.id.btn_settings).setNextFocusDownId(R.id.btn_toggle);
        View start = a.findViewById(R.id.btn_toggle);
        start.post(start::requestFocus);
    }

    /** Left from the settings side, with nothing more to the left there, goes to Start. */
    static boolean left(Activity a, KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_DPAD_LEFT || e.getAction() != KeyEvent.ACTION_DOWN) return false;
        View f = a.getCurrentFocus(), main = a.findViewById(R.id.pane_main);
        if (f == null || !inside(f, main)) return false;
        View next = f.focusSearch(View.FOCUS_LEFT);
        if (next != null && next != f && inside(next, main)) return false;
        View start = a.findViewById(R.id.btn_toggle);
        return start.isShown() && start.requestFocus();
    }

    /** The focus to {@code v}, or to the first thing inside it that takes one. */
    static void focusIn(View v) {
        if (v.isFocusable() && v.isShown() && v.requestFocus()) return;
        if (!(v instanceof ViewGroup)) return;
        ArrayList<View> all = new ArrayList<>();
        v.addFocusables(all, View.FOCUS_FORWARD);
        for (View f : all) if (f.isShown() && f.requestFocus()) return;
    }

    static boolean inside(View v, View parent) {
        for (View p = v; p != null; p = p.getParent() instanceof View ? (View) p.getParent() : null) if (p == parent) return true;
        return false;
    }

    private static void ring(View v) {
        if (v.isFocusable() && v.getForeground() == null && !(v instanceof ScrollView)) v.setForeground(ringFor(v));
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) ring(g.getChildAt(i));
        }
    }

    /** A ring that follows the control's shape: round for an icon button, else its corners. */
    private static Drawable ringFor(View v) {
        float d = v.getResources().getDisplayMetrics().density;
        TypedValue t = new TypedValue();
        v.getContext().getTheme().resolveAttribute(R.attr.appText, t, true);
        GradientDrawable g = new GradientDrawable();
        boolean round = v instanceof ImageButton;
        if (round) g.setShape(GradientDrawable.OVAL);
        else g.setCornerRadius(v instanceof MaterialButton ? ((MaterialButton) v).getCornerRadius() : 18 * d);
        g.setStroke(Math.round(4 * d), t.data);
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, g);
        return s;
    }
}
