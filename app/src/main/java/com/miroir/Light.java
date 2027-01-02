package com.miroir;

import com.miroir.core.ErrorReporter;

import android.content.Context;
import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Miroir Light: the edition for weaker phones. {@link #ON} is a constant, so code behind
 * {@code if (!Light.ON)} isn't even in its APK.
 *
 * What it shows, serves and takes over ADB is a list frozen in its assets
 * (app/src/light/assets/light-allowlist.txt): anything added to Miroir later is left out of
 * Light by itself, until it is put on the list. In the full edition everything here lets all through.
 */
final class Light {

    static final boolean ON = BuildConfig.LIGHT;
    static final String LIST = "light-allowlist.txt";

    /** Miroir's own layouts: only the ids they declare are hidden, never Android's or a library's. */
    static final int[] LAYOUTS = {R.layout.activity_main, R.layout.activity_control_setup, R.layout.dialog_ip, R.layout.dialog_networks,
        R.layout.dialog_qr, R.layout.item_cast, R.layout.item_tv_target, R.layout.item_ip, R.layout.item_preset,
        R.layout.item_mod_step, R.layout.item_mod_level, R.layout.dialog_mod_step, R.layout.item_push_target,
        R.layout.item_setting_switch, R.layout.item_setting_text, R.layout.item_setting_status, R.layout.item_setting_group, R.layout.row_license};

    private static volatile Set<String> views, routes, keys, actions, ours;

    private Light() {}

    /**
     * Hides every view under {@code root} whose id isn't on the list, now and before each frame:
     * code that shows a section again later can't bring it back.
     */
    static void hideUnlisted(View root) {
        if (!ON || root == null) return;
        load(root.getContext());
        Resources res = root.getResources();
        // One walk finds them; each frame then only looks at those, not at the whole screen
        java.util.List<View> unlisted = new java.util.ArrayList<>();
        find(root, res, unlisted);
        java.util.Set<ViewGroup> parents = new java.util.HashSet<>();
        hide(unlisted, parents);
        // Something shown since is hidden before it is ever drawn: that frame is skipped
        root.getViewTreeObserver().addOnPreDrawListener(() -> !hide(unlisted, parents));
    }

    private static void find(View v, Resources res, java.util.List<View> unlisted) {
        int id = v.getId();
        if (id != View.NO_ID && !allowed(id, res)) {
            unlisted.add(v);
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) find(g.getChildAt(i), res, unlisted);
        }
    }

    /** Returns whether it hid something that was showing. */
    private static boolean hide(java.util.List<View> unlisted, java.util.Set<ViewGroup> parents) {
        boolean hid = false;
        parents.clear();
        for (View v : unlisted) {
            if (v.getVisibility() != View.GONE) {
                v.setVisibility(View.GONE);
                hid = true;
            }
            // Asked each time: the layout moves sections between columns as the window changes
            if (v.getParent() instanceof ViewGroup) parents.add((ViewGroup) v.getParent());
        }
        for (ViewGroup g : parents) hid |= tidyDividers(g);
        return hid;
    }

    private static final java.util.Set<View> hiddenDividers =
        java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /** A line between rows, as the Divider style draws it: a plain view, no id, 1 dp tall. */
    private static boolean divider(View v) {
        return v.getClass() == View.class && v.getId() == View.NO_ID && v.getLayoutParams() != null
            && v.getLayoutParams().height > 0 && v.getLayoutParams().height <= 2 * v.getResources().getDisplayMetrics().density;
    }

    /**
     * Where Light hid rows, the lines that separated them would show as empty gaps: a line with no
     * row left above it, or none below, goes too (and comes back if its rows do).
     */
    private static boolean tidyDividers(ViewGroup g) {
        boolean changed = false, rowAbove = false;
        View pending = null;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (divider(c)) {
                if (!(c.getVisibility() != View.GONE || hiddenDividers.contains(c))) continue;
                // Kept only if a row comes before it and another after it, and one per gap
                if (rowAbove) pending = c;
                else changed |= setDivider(c, false);
                rowAbove = false;
            } else if (c.getVisibility() != View.GONE) {
                if (pending != null) changed |= setDivider(pending, true);
                pending = null;
                rowAbove = true;
            }
        }
        if (pending != null) changed |= setDivider(pending, false);
        return changed;
    }

    private static boolean setDivider(View d, boolean show) {
        if (show) {
            if (!hiddenDividers.remove(d)) return false;
            d.setVisibility(View.VISIBLE);
            return true;
        }
        if (d.getVisibility() == View.GONE) return false;
        hiddenDividers.add(d);
        d.setVisibility(View.GONE);
        return true;
    }

    private static final java.util.Map<Integer, Boolean> byId = new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean allowed(int id, Resources res) {
        Boolean known = byId.get(id);
        if (known != null) return known;
        boolean ok;
        try {
            String name = res.getResourceEntryName(id);
            ok = !ours.contains(name) || views.contains(name);
        } catch (Resources.NotFoundException e) {
            // Made in code, not in a layout: what it sits in decides
            ok = true;
        }
        byId.put(id, ok);
        return ok;
    }

    /** Whether the web server answers {@code path}; Light gives the viewer page for the rest. */
    static boolean route(Context c, String path) {
        if (!ON) return true;
        load(c);
        return routes.contains(path);
    }

    /** Whether Light does the intent action {@code com.miroir.<name>}. */
    static boolean action(Context c, String name) {
        if (!ON) return true;
        load(c);
        return actions.contains(name);
    }

    /** Whether {@code com.miroir.SET} takes {@code key}. */
    static boolean key(Context c, String key) {
        if (!ON) return true;
        load(c);
        return keys.contains(key);
    }

    /** The ids a layout declares, read from the layout itself. */
    static Set<String> idsIn(Resources res, int layout) {
        Set<String> ids = new HashSet<>();
        try (android.content.res.XmlResourceParser p = res.getLayout(layout)) {
            for (int e = p.getEventType(); e != org.xmlpull.v1.XmlPullParser.END_DOCUMENT; e = p.next()) {
                if (e != org.xmlpull.v1.XmlPullParser.START_TAG) continue;
                int id = p.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "id", 0);
                if (id != 0) {
                    try { ids.add(res.getResourceEntryName(id)); } catch (Resources.NotFoundException ignored) {}
                }
            }
        } catch (Exception e) {
            ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "Light: couldn't read a layout: " + e.getMessage());
        }
        return ids;
    }

    private static void load(Context c) {
        if (views != null) return;
        synchronized (Light.class) {
            if (views != null) return;
            Set<String> v = new HashSet<>(), r = new HashSet<>(), k = new HashSet<>(), a = new HashSet<>();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(
                    c.getAssets().open(LIST), StandardCharsets.UTF_8))) {
                for (String line; (line = in.readLine()) != null; ) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] p = line.split("\\s+", 2);
                    if (p.length < 2) continue;
                    switch (p[0]) {
                        case "view":  v.add(p[1]); break;
                        case "route": r.add(p[1]); break;
                        case "key":   k.add(p[1]); break;
                        case "action": a.add(p[1]); break;
                        default: break;
                    }
                }
            } catch (IOException e) {
                // No list, nothing extra: Light shows the least rather than everything
                ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "Light: no " + LIST + ": " + e.getMessage());
            }
            Set<String> o = new HashSet<>();
            for (int layout : LAYOUTS) o.addAll(idsIn(c.getResources(), layout));
            ours = Collections.unmodifiableSet(o);
            routes = Collections.unmodifiableSet(r);
            keys = Collections.unmodifiableSet(k);
            actions = Collections.unmodifiableSet(a);
            views = Collections.unmodifiableSet(v);
        }
    }
}
