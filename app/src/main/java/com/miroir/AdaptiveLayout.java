package com.miroir;

import android.app.Activity;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.view.ViewCompat;

import java.util.HashSet;
import java.util.Set;

/**
 * Arranges the main screen for a portrait phone, a landscape phone or a tablet. The same views
 * are moved around rather than inflated again, so rotating or unfolding keeps every listener,
 * half-typed field and the running stream's state.
 */
final class AdaptiveLayout {

    enum Format { PORTRAIT, LANDSCAPE, TABLET }

    private static final String STATE_OPEN = "open_sections";

    private static final int[] SECTIONS  = {R.id.section_picture, R.id.section_sound, R.id.section_access, R.id.section_control, R.id.section_network, R.id.section_other};
    private static final int[] HEADERS   = {R.id.header_picture,  R.id.header_sound,  R.id.header_access,  R.id.header_control,  R.id.header_network, R.id.header_other};
    private static final int[] SUMMARIES = {R.id.summary_picture, R.id.summary_sound, R.id.summary_access, R.id.summary_control, R.id.summary_network, R.id.summary_other};
    private static final int[] ARROWS    = {R.id.arrow_picture,   R.id.arrow_sound,   R.id.arrow_access,   R.id.arrow_control,   R.id.arrow_network, R.id.arrow_other};
    private static final int[] BODIES    = {R.id.body_picture,    R.id.body_sound,    R.id.body_access,    R.id.body_control,    R.id.body_network, R.id.body_other};
    static final int PICTURE = 0, SOUND = 1, ACCESS = 2, CONTROL = 3, NETWORK = 4;

    private final Activity activity;
    private final float density;
    private final Set<Integer> open = new HashSet<>();
    private Format format;

    AdaptiveLayout(Activity activity, Bundle saved) {
        this.activity = activity;
        density = activity.getResources().getDisplayMetrics().density;
        int[] before = saved != null ? saved.getIntArray(STATE_OPEN) : null;
        for (int i : before != null ? before : new int[]{ACCESS}) open.add(i);
        for (int i = 0; i < SECTIONS.length; i++) {
            int section = i;
            View header = find(HEADERS[i]);
            header.setOnClickListener(v -> toggle(section));
            ViewCompat.setAccessibilityHeading(header, true);
            header.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    if (format == Format.TABLET) return;
                    info.addAction(open.contains(section) ? AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE
                        : AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND);
                }
                @Override public boolean performAccessibilityAction(View host, int action, Bundle args) {
                    if (action == AccessibilityNodeInfo.ACTION_EXPAND || action == AccessibilityNodeInfo.ACTION_COLLAPSE) {
                        toggle(section);
                        return true;
                    }
                    return super.performAccessibilityAction(host, action, args);
                }
            });
        }
        apply(activity.getResources().getConfiguration());
    }

    /** Sizes are the app's own window, so split screen gets the layout that fits it. */
    static Format formatFor(int widthDp, int heightDp) {
        if (Math.min(widthDp, heightDp) >= 600) return Format.TABLET;
        // Narrower than this, two panes are tighter than one
        return widthDp > heightDp && widthDp >= 560 ? Format.LANDSCAPE : Format.PORTRAIT;
    }

    static int streamPaneDp(Format format, int widthDp) {
        return format == Format.TABLET ? Math.min(320, widthDp * 2 / 5) : widthDp * 2 / 5;
    }

    Format format() { return format; }

    void save(Bundle out) {
        int[] list = new int[open.size()];
        int n = 0;
        for (int i : open) list[n++] = i;
        out.putIntArray(STATE_OPEN, list);
    }

    void setSummary(int section, String text) { ((TextView) find(SUMMARIES[section])).setText(text); }

    void apply(Configuration config) {
        int width = config.screenWidthDp;
        format = formatFor(width, config.screenHeightDp);
        boolean beside = format != Format.PORTRAIT;
        int paneDp = beside ? streamPaneDp(format, width) : 0;
        int settingsDp = width - paneDp - 40;

        LinearLayout root = find(R.id.layout_root), pane = find(R.id.pane_stream), settings = find(R.id.layout_settings);
        View stream = find(R.id.block_stream), actions = find(R.id.block_actions), scroll = find(R.id.scroll_settings);
        root.setOrientation(beside ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        pane.setVisibility(beside ? View.VISIBLE : View.GONE);
        pane.setLayoutParams(new LinearLayout.LayoutParams(px(paneDp), ViewGroup.LayoutParams.MATCH_PARENT));
        scroll.setLayoutParams(beside
            ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1)
            : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        move(stream, beside ? find(R.id.slot_stream) : settings, 0);
        move(actions, beside ? pane : root, -1);
        // The settings' own padding already makes the gap between the two panes
        actions.setPaddingRelative(px(20), actions.getPaddingTop(), px(beside ? 0 : 20), actions.getPaddingBottom());
        find(R.id.tv_tagline).setVisibility(beside ? View.INVISIBLE : View.VISIBLE);
        find(R.id.tv_status_label).setVisibility(beside ? View.GONE : View.VISIBLE);

        boolean fourPresets = settingsDp >= 520;
        ((LinearLayout) find(R.id.layout_presets)).setOrientation(fourPresets ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        presetRow(R.id.row_presets_1, fourPresets, false);
        presetRow(R.id.row_presets_2, fourPresets, true);

        boolean twoColumns = format == Format.TABLET && settingsDp >= 600;
        LinearLayout start = find(R.id.column_start), end = find(R.id.column_end);
        end.setVisibility(twoColumns ? View.VISIBLE : View.GONE);
        int inStart = 0, inEnd = 0;
        for (int i = 0; i < SECTIONS.length; i++) {
            if (twoColumns && i % 2 == 1) move(find(SECTIONS[i]), end, inEnd++);
            else move(find(SECTIONS[i]), start, inStart++);
            refresh(i);
        }
    }

    private void presetRow(int id, boolean sideBySide, boolean second) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            sideBySide ? 0 : ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, sideBySide ? 1 : 0);
        if (sideBySide && second) lp.setMarginStart(px(6));
        find(id).setLayoutParams(lp);
    }

    private void toggle(int section) {
        if (format == Format.TABLET) return;
        if (!open.remove(section)) open.add(section);
        refresh(section);
    }

    private void refresh(int i) {
        boolean tablet = format == Format.TABLET, shown = tablet || open.contains(i);
        find(BODIES[i]).setVisibility(shown ? View.VISIBLE : View.GONE);
        find(SUMMARIES[i]).setVisibility(tablet ? View.INVISIBLE : View.VISIBLE);
        find(ARROWS[i]).setVisibility(tablet ? View.GONE : View.VISIBLE);
        find(ARROWS[i]).setRotation(shown ? 180 : 0);
        find(HEADERS[i]).setClickable(!tablet);
    }

    /** Puts {@code v} at {@code index} of {@code parent}, or last for -1; leaves it alone if it's there. */
    private static void move(View v, ViewGroup parent, int index) {
        ViewGroup old = (ViewGroup) v.getParent();
        if (old == parent && (index < 0 ? old.indexOfChild(v) == old.getChildCount() - 1 : old.indexOfChild(v) == index)) return;
        old.removeView(v);
        parent.addView(v, index, new ViewGroup.MarginLayoutParams((ViewGroup.MarginLayoutParams) v.getLayoutParams()));
    }

    private int px(int dp) { return Math.round(dp * density); }

    private <T extends View> T find(int id) { return activity.findViewById(id); }
}
