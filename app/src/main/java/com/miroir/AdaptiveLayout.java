package com.miroir;

import android.app.Activity;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.view.ViewCompat;

/**
 * Arranges the main screen for a portrait phone, a landscape phone or a tablet, and shows one page
 * of it at a time: the start page, the list of settings, or one section of them. The same views
 * are moved around rather than inflated again, so rotating or unfolding keeps every listener,
 * half-typed field and the running stream's state.
 */
final class AdaptiveLayout {

    enum Format { PORTRAIT, LANDSCAPE, TABLET }

    /** Pages besides the sections, which are numbered from 0 like {@link #SECTIONS}. */
    static final int HOME = -2, SETTINGS = -1;
    static final int PICTURE = 0, SOUND = 1, NETWORK = 2, TARGETS = 3, DIAGNOSTICS = 4, MODS = 5;
    /** A target's own page, opened from Where the stream goes. */
    static final int BROWSERS = 6, DIRECT = 7, RTSP = 8, ONVIF = 9;
    /** The audio composer, beside the video one (MODS). */
    static final int AUDIO_MODS = 10;
    /** RTMP's page, a target with no viewers coming in */
    static final int RTMP = 11;
    /** WHIP's page, a push too */
    static final int WHIP = 12;
    /** A plugin's push, drawn from what it declares (PushPage) */
    static final int PUSH = 13;
    /** About, from the settings list or any small version */
    static final int ABOUT = 14;

    private static final String STATE_PAGE = "page", STATE_TRAIL = "trail";

    private static final int[] SECTIONS  = {R.id.section_picture, R.id.section_sound, R.id.section_network, R.id.section_targets, R.id.section_diagnostics, R.id.section_mods,
        R.id.section_browsers, R.id.section_direct, R.id.section_rtsp, R.id.section_onvif, R.id.section_audio_mods, R.id.section_rtmp, R.id.section_whip, R.id.section_push, R.id.section_about};
    private static final int[] HEADERS   = {R.id.header_picture,  R.id.header_sound,  R.id.header_network,  R.id.header_targets,  R.id.header_diagnostics, R.id.header_mods,
        R.id.row_target_browsers, R.id.row_target_direct, R.id.row_target_rtsp, R.id.row_target_onvif, R.id.header_audio_mods, R.id.row_target_rtmp, R.id.row_target_whip, R.id.header_push, R.id.header_about};
    private static final int[] SUMMARIES = {R.id.summary_picture, R.id.summary_sound, R.id.summary_network, R.id.summary_targets, R.id.summary_diagnostics, R.id.summary_mods,
        R.id.summary_browsers, R.id.summary_direct, R.id.summary_rtsp, R.id.summary_onvif, R.id.summary_audio_mods, R.id.summary_rtmp, R.id.summary_whip, R.id.summary_push, R.id.summary_about};
    private static final int[] TITLES    = {R.string.section_picture, R.string.section_sound, R.string.section_network, R.string.section_targets, R.string.section_diagnostics, R.string.video_composer,
        R.string.targets_browsers, R.string.direct_links_label, R.string.rtsp_label, R.string.onvif_label, R.string.audio_composer, R.string.rtmp_label, R.string.whip_label, R.string.section_targets, R.string.about};
    /** The targets that ask who may watch: Who can watch shows on each of their pages. */
    private static final int[] GUARDED = {BROWSERS, DIRECT, RTSP, ONVIF};
    private static final int[] WHO_SLOTS = {R.id.slot_who_browsers, R.id.slot_who_direct, R.id.slot_who_rtsp, R.id.slot_who_onvif};

    private final Activity activity;
    private final float density;
    private final Runnable onPage;
    private int page;
    /** The pages the open one was reached through, which Back goes to, the last one first. */
    private final java.util.ArrayList<Integer> trail = new java.util.ArrayList<>();
    private Format format;
    private boolean twoColumns;

    /** {@code onPage} runs after every change of page, such as to let Back go to the one before. */
    AdaptiveLayout(Activity activity, Bundle saved, Runnable onPage) {
        this.activity = activity;
        this.onPage = onPage;
        density = activity.getResources().getDisplayMetrics().density;
        page = saved != null ? saved.getInt(STATE_PAGE, HOME) : HOME;
        int[] was = saved != null ? saved.getIntArray(STATE_TRAIL) : null;
        if (was != null) for (int p : was) trail.add(p);
        for (int i = 0; i < SECTIONS.length; i++) {
            int section = i;
            find(HEADERS[i]).setOnClickListener(v -> open(section));
        }
        // Light serves browsers alone: its Where the stream goes is the Browsers page
        if (Light.ON) find(R.id.header_targets).setOnClickListener(v -> open(BROWSERS));
        find(R.id.btn_settings).setOnClickListener(v -> open(SETTINGS));
        find(R.id.btn_settings_back).setOnClickListener(v -> back());
        find(R.id.btn_detail_back).setOnClickListener(v -> back());
        apply(activity.getResources().getConfiguration());
    }

    /** Sizes are the app's own window, so split screen gets the layout that fits it. */
    static Format formatFor(int widthDp, int heightDp) {
        if (Math.min(widthDp, heightDp) >= 600) return Format.TABLET;
        // Narrower than this, two panes are tighter than one
        return widthDp > heightDp && widthDp >= 560 ? Format.LANDSCAPE : Format.PORTRAIT;
    }

    static int streamPaneDp(Format format, int widthDp) {
        return format == Format.TABLET ? Math.min(360, widthDp * 2 / 5) : widthDp * 2 / 5;
    }

    Format format() { return format; }

    int page() { return page; }

    private String pushTitle;

    /** Opens the push page PushPage just drew, under {@code title}. */
    void openPush(String title) {
        pushTitle = title;
        if (page == PUSH) show(); else open(PUSH);
    }

    void save(Bundle out) {
        out.putInt(STATE_PAGE, page);
        int[] t = new int[trail.size()];
        for (int i = 0; i < t.length; i++) t[i] = trail.get(i);
        out.putIntArray(STATE_TRAIL, t);
    }

    void setSummary(int section, String text) { ((TextView) find(SUMMARIES[section])).setText(text); }

    /** Opens {@code to}: {@link #HOME}, {@link #SETTINGS} or a section. */
    void open(int to) {
        if (to == page) return;
        if (to < 0) trail.clear();
        else if (!trail.contains(to)) trail.add(page);
        else while (!trail.isEmpty() && trail.remove(trail.size() - 1) != to) { /* back up to it */ }
        go(to);
    }

    private void go(int to) {
        int left = page;
        page = to;
        show();
        ((ScrollView) find(R.id.scroll_settings)).scrollTo(0, 0);
        // Screen readers go to the new page's top, and say its name
        View top = find(page >= 0 ? R.id.btn_detail_back : page == SETTINGS && format != Format.TABLET ? R.id.btn_settings_back : R.id.btn_toggle);
        top.post(() -> top.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED));
        // A TV remote's focus goes into the new page, or back to the section it came out of
        if (isTv(activity)) {
            View into = left >= 0 && page < 0 ? find(HEADERS[left]) : null;
            View pageView = find(page >= 0 ? SECTIONS[page] : page == SETTINGS ? R.id.page_settings : R.id.btn_toggle);
            pageView.post(() -> TvFocus.focusIn(into != null && into.isShown() ? into : pageView));
        }
        onPage.run();
    }

    /** Goes one page up; false on the start page, where Back leaves the app as usual. */
    boolean back() {
        if (page == HOME) return false;
        int to = trail.isEmpty() ? HOME : trail.remove(trail.size() - 1);
        // Tablets show the settings on the start page already
        if (to == SETTINGS && format == Format.TABLET || to == HOME) { trail.clear(); to = HOME; }
        go(to);
        return true;
    }

    void apply(Configuration config) {
        int width = config.screenWidthDp;
        format = formatFor(width, config.screenHeightDp);
        // The settings list is part of a tablet's start page
        if (format == Format.TABLET && page == SETTINGS) page = HOME;
        boolean beside = format != Format.PORTRAIT;
        int paneDp = beside ? streamPaneDp(format, width) : 0;
        int mainDp = width - paneDp - 40;

        View pane = find(R.id.pane_stream);
        pane.setVisibility(beside ? View.VISIBLE : View.GONE);
        pane.setLayoutParams(new LinearLayout.LayoutParams(px(paneDp), ViewGroup.LayoutParams.MATCH_PARENT));
        move(find(R.id.block_stream), beside ? find(R.id.slot_stream) : find(R.id.layout_settings), 0);
        move(find(R.id.block_actions), beside ? find(R.id.pane_stream) : find(R.id.pane_main), -1);
        View actions = find(R.id.block_actions);
        // The other pane's own padding already makes the gap between the two
        actions.setPaddingRelative(px(20), actions.getPaddingTop(), px(beside ? 0 : 20), actions.getPaddingBottom());

        // A landscape phone has little height: the address goes beside its code, in the wide pane
        boolean wideCard = format == Format.LANDSCAPE;
        move(find(R.id.card_stream), wideCard ? find(R.id.page_home) : find(R.id.block_stream), wideCard ? 0 : -1);
        ((LinearLayout) find(R.id.layout_stream_card)).setOrientation(wideCard ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        // A TV is read from across the room: a bigger code and address
        boolean tv = isTv(activity);
        int qr = px(tv ? 200 : wideCard ? 132 : 200);
        // The biggest the address gets; MainActivity shrinks it to fit one line
        find(R.id.tv_url).setTag(tv ? 22f : wideCard ? 18f : 22f);
        // A TV has no share sheet, and its clipboard reaches nobody
        find(R.id.row_url_actions).setVisibility(tv ? View.GONE : View.VISIBLE);
        // Big text puts Share and Copy one above the other anyway
        stack(find(R.id.row_url_actions), wideCard || activity.getResources().getConfiguration().fontScale >= 1.3f);
        // Three across split their words with big text
        stack(find(R.id.row_av), activity.getResources().getConfiguration().fontScale >= 1.3f);
        for (int row : new int[]{R.id.row_picture_source, R.id.row_sound_quality, R.id.row_sound_quality2, R.id.row_sound_rate, R.id.row_sound_encoding})
            stack(find(row), activity.getResources().getConfiguration().fontScale >= 1.3f);
        LinearLayout.LayoutParams qrParams = new LinearLayout.LayoutParams(qr, qr);
        if (wideCard) qrParams.setMarginEnd(px(18)); else qrParams.bottomMargin = px(14);
        find(R.id.iv_qr_inline).setLayoutParams(qrParams);
        find(R.id.block_address).setLayoutParams(wideCard
            ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1)
            : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // On a TV, three across in two rows: four across split their names at TV sizes
        if (tv) {
            move(find(R.id.btn_preset_dashboard), find(R.id.row_presets_1), -1);
            move(find(R.id.btn_preset_low_bandwidth), find(R.id.row_presets_3), 0);
            find(R.id.row_presets_2).setVisibility(View.GONE);
        }
        boolean fourPresets = mainDp >= 520 && !tv;
        ((LinearLayout) find(R.id.grid_presets)).setOrientation(fourPresets ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        presetRow(R.id.row_presets_1, fourPresets, false);
        presetRow(R.id.row_presets_2, fourPresets, true);
        // With big text, two cards side by side split their names
        boolean onePerLine = !fourPresets && activity.getResources().getConfiguration().fontScale >= 1.3f;
        for (int row : new int[]{R.id.row_presets_1, R.id.row_presets_2, R.id.row_presets_3}) {
            LinearLayout r = find(row);
            r.setOrientation(onePerLine ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            for (int i = 0; i < r.getChildCount(); i++) {
                LinearLayout.LayoutParams lp = onePerLine
                    ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
                lp.bottomMargin = px(10);
                if (!onePerLine && i < r.getChildCount() - 1) lp.setMarginEnd(px(10));
                r.getChildAt(i).setLayoutParams(lp);
            }
        }

        twoColumns = format == Format.TABLET && mainDp >= 600;
        LinearLayout start = find(R.id.column_start), end = find(R.id.column_end);
        end.setVisibility(twoColumns ? View.VISIBLE : View.GONE);
        move(find(R.id.group_people), twoColumns ? end : start, twoColumns ? 0 : -1);
        if (twoColumns) {
            move(find(R.id.group_system), end, -1);
            move(find(R.id.group_toggles), end, -1);
        } else {
            LinearLayout settings = find(R.id.page_settings);
            int after = settings.indexOfChild((View) start.getParent());
            move(find(R.id.group_system), settings, after + 1);
            move(find(R.id.group_toggles), settings, after + 2);
        }
        show();
    }

    /** Puts the page's views on screen, for the current format. */
    private void show() {
        boolean tablet = format == Format.TABLET, portrait = format == Format.PORTRAIT, home = page == HOME;
        // On a wide tablet, the picture settings sit open on the start page
        boolean pictureHere = twoColumns && home;
        move(find(R.id.section_picture), pictureHere ? find(R.id.column_start) : find(R.id.slot_detail), 0);
        find(R.id.header_picture).setVisibility(pictureHere ? View.GONE : View.VISIBLE);

        find(R.id.page_home).setVisibility(home ? View.VISIBLE : View.GONE);
        find(R.id.page_settings).setVisibility(page == SETTINGS || (tablet && home) ? View.VISIBLE : View.GONE);
        find(R.id.bar_settings).setVisibility(tablet ? View.GONE : View.VISIBLE);
        find(R.id.page_detail).setVisibility(page >= 0 ? View.VISIBLE : View.GONE);
        // A tablet's start page shows the version already, beside What are you sharing
        find(R.id.row_footer).setVisibility(tablet && home ? View.GONE : View.VISIBLE);
        find(R.id.btn_settings).setVisibility(tablet ? View.GONE : View.VISIBLE);
        for (int i = 0; i < SECTIONS.length; i++) {
            boolean shown = i == page || (i == PICTURE && pictureHere);
            find(SECTIONS[i]).setVisibility(shown ? View.VISIBLE : View.GONE);
        }
        // Who can watch is one setting for every target that asks: it goes to the open one's page
        View who = find(R.id.section_access);
        int whoSlot = R.id.slot_who_browsers;
        for (int i = 0; i < GUARDED.length; i++) if (page == GUARDED[i]) whoSlot = WHO_SLOTS[i];
        move(who, find(whoSlot), -1);
        if (page >= 0) {
            TextView title = find(R.id.tv_detail_title);
            if (page == PUSH && pushTitle != null) title.setText(pushTitle); else title.setText(TITLES[page]);
            ViewCompat.setAccessibilityPaneTitle(find(R.id.page_detail), title.getText());
        }
        // A phone held upright shows the stream and its buttons on the start page only
        find(R.id.block_stream).setVisibility(!portrait || home ? View.VISIBLE : View.GONE);
        find(R.id.block_actions).setVisibility(!portrait || home ? View.VISIBLE : View.GONE);
    }

    boolean tablet() { return format == Format.TABLET; }

    private void stack(LinearLayout row, boolean vertical) {
        row.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        for (int i = 0; i < row.getChildCount(); i++) {
            LinearLayout.LayoutParams lp = vertical
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            if (vertical && i > 0) lp.topMargin = px(4);
            if (!vertical && i < row.getChildCount() - 1) lp.setMarginEnd(px(10));
            row.getChildAt(i).setLayoutParams(lp);
        }
    }

    private void presetRow(int id, boolean sideBySide, boolean second) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            sideBySide ? 0 : ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, sideBySide ? 1 : 0);
        if (sideBySide && second) lp.setMarginStart(px(10));
        find(id).setLayoutParams(lp);
    }

    /** Puts {@code v} at {@code index} of {@code parent}, or last for -1; leaves it alone if it's there. */
    private static void move(View v, ViewGroup parent, int index) {
        ViewGroup old = (ViewGroup) v.getParent();
        if (old == parent && (index < 0 ? old.indexOfChild(v) == old.getChildCount() - 1 : old.indexOfChild(v) == index)) return;
        old.removeView(v);
        parent.addView(v, index < 0 ? -1 : Math.min(index, parent.getChildCount()),
            new ViewGroup.MarginLayoutParams((ViewGroup.MarginLayoutParams) v.getLayoutParams()));
    }

    /** Android TV and Google TV, told by the system rather than by size: a 1080p TV is as big as a landscape phone. */
    static boolean isTv(android.content.Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    private int px(int dp) { return Math.round(dp * density); }

    private <T extends View> T find(int id) { return activity.findViewById(id); }
}
