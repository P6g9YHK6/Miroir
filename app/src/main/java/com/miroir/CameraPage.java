package com.miroir;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.List;

/**
 * The Camera settings page: whether a camera shows, instead of the screen or on top of it, which
 * lens, and where. A tap on Back or Front picks that side; a long press lists all its lenses.
 */
final class CameraPage {

    interface Host {
        /** Asks for the camera permission, then runs {@code then} with the answer. */
        void askCamera(androidx.core.util.Consumer<Boolean> then);
        /** Something changed: send it to a running stream and refresh the summaries. */
        void changed();
        int color(int attr);
        /** A camera bubble is on in the video composer. */
        boolean bubbles();
        /**
         * Bubbles on (the first one, or a new one first in the chain) or all off. {@code value}: the
         * bubble's words to change ("tl", "large"), or null. {@code second}: one for the second camera too.
         */
        void bubble(boolean on, String value, boolean second);
    }

    static final String KEY_MODE = "camera_mode", KEY_FRONT = "camera_front", KEY_BACK_LENS = "camera_lens_back",
        KEY_FRONT_LENS = "camera_lens_front", KEY_CORNER = "camera_corner", KEY_SIZE = "camera_size",
        KEY_TURN = "camera_turn", KEY_SECOND = "camera_second", KEY_LAYOUT = "camera_layout";
    /** How two cameras share the picture, as the settings and adb name them. */
    static final String[] LAYOUTS = {"bubble", "side", "stack"};
    /** The fixed turns, clockwise. Below 0 in the settings: with the phone. */
    static final int[] TURNS = {0, 90, 180, 270};

    private final Activity activity;
    private final Settings settings;
    private final Host host;
    private final RadioGroup modes;
    private final Button back, front;
    private final ImageButton[] corners = new ImageButton[4];
    private final Button[] sizes = new Button[3];
    private final Button turnAuto;
    private final Button[] turns = new Button[4];
    private final Button[] layouts = new Button[3];
    private final androidx.appcompat.widget.SwitchCompat second;
    private List<com.miroir.core.Camera.Lens> lenses;
    private boolean setting;

    CameraPage(Activity a, Settings settings, Host host) {
        this.activity = a;
        this.settings = settings;
        this.host = host;
        modes = a.findViewById(R.id.group_camera_mode);
        back = a.findViewById(R.id.btn_lens_back);
        front = a.findViewById(R.id.btn_lens_front);
        int[] cornerIds = {R.id.btn_corner_tl, R.id.btn_corner_tr, R.id.btn_corner_bl, R.id.btn_corner_br};
        int[] sizeIds = {R.id.btn_camera_small, R.id.btn_camera_medium, R.id.btn_camera_large};
        for (int i = 0; i < 4; i++) {
            int corner = i;
            corners[i] = a.findViewById(cornerIds[i]);
            corners[i].setOnClickListener(v -> { settings.putInt(KEY_CORNER, corner); refresh(); host.changed(); });
        }
        for (int i = 0; i < 3; i++) {
            int size = i;
            sizes[i] = a.findViewById(sizeIds[i]);
            sizes[i].setOnClickListener(v -> { settings.putInt(KEY_SIZE, size); refresh(); host.changed(); });
        }
        turnAuto = a.findViewById(R.id.btn_turn_auto);
        turnAuto.setOnClickListener(v -> { settings.putInt(KEY_TURN, -1); refresh(); host.changed(); });
        int[] turnIds = {R.id.btn_turn_0, R.id.btn_turn_90, R.id.btn_turn_180, R.id.btn_turn_270};
        for (int i = 0; i < 4; i++) {
            int turn = TURNS[i];
            turns[i] = a.findViewById(turnIds[i]);
            turns[i].setText(a.getString(R.string.degrees, turn));
            turns[i].setContentDescription(a.getString(R.string.turn_fixed, turn));
            turns[i].setOnClickListener(v -> { settings.putInt(KEY_TURN, turn); refresh(); host.changed(); });
        }
        // With big text, three words side by side would break inside a word
        if (a.getResources().getConfiguration().fontScale >= 1.3f) {
            LinearLayout row = (LinearLayout) sizes[0].getParent();
            row.setOrientation(LinearLayout.VERTICAL);
            for (Button b : sizes) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = dp(6);
                b.setLayoutParams(lp);
                b.setMinHeight(dp(48));
            }
        }
        second = a.findViewById(R.id.switch_camera_second);
        second.setOnCheckedChangeListener((b, on) -> {
            if (setting) return;
            if (on) MiroirService.tryBothAgain();
            settings.putBoolean(KEY_SECOND, on);
            // Over the screen, the second camera gets its own bubble
            if (on && mode() == Compositor.OVER) host.bubble(true, null, true);
            refresh();
            host.changed();
        });
        int[] layoutIds = {R.id.btn_layout_bubble, R.id.btn_layout_side, R.id.btn_layout_stack};
        for (int i = 0; i < 3; i++) {
            int layout = i;
            layouts[i] = a.findViewById(layoutIds[i]);
            layouts[i].setOnClickListener(v -> { settings.putInt(KEY_LAYOUT, layout); refresh(); host.changed(); });
        }
        setUpSide(back, false);
        setUpSide(front, true);
        modes.setOnCheckedChangeListener((g, id) -> {
            if (setting) return;
            int mode = id == R.id.radio_camera_instead ? Compositor.INSTEAD : id == R.id.radio_camera_over ? Compositor.OVER : 0;
            if (mode == 0) { setMode(0); return; }
            if (lenses().isEmpty()) {
                android.widget.Toast.makeText(a, R.string.no_camera, android.widget.Toast.LENGTH_LONG).show();
                refresh();
                return;
            }
            host.askCamera(granted -> {
                if (granted) setMode(mode);
                else android.widget.Toast.makeText(a, R.string.camera_denied, android.widget.Toast.LENGTH_LONG).show();
                refresh();
            });
        });
        refresh();
    }

    private void setUpSide(Button b, boolean isFront) {
        b.setOnClickListener(v -> {
            settings.putBoolean(KEY_FRONT, isFront);
            refresh();
            host.changed();
        });
        b.setOnLongClickListener(v -> { showLenses(isFront); return true; });
        // A long press is hard to find with a screen reader: offer it as an action of its own
        ViewCompat.replaceAccessibilityAction(b, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
            activity.getString(R.string.lens_choose), (view, args) -> { showLenses(isFront); return true; });
    }

    private List<com.miroir.core.Camera.Lens> lenses() {
        if (lenses == null) lenses = MiroirService.lenses(activity);
        return lenses;
    }

    private void setMode(int mode) { setMode(mode, null); }

    /** Over the screen is a bubble in the video composer; the settings keep only the camera alone. */
    private void setMode(int mode, String bubble) {
        settings.putInt(KEY_MODE, mode == Compositor.INSTEAD ? Compositor.INSTEAD : 0);
        if (mode == Compositor.OVER) host.bubble(true, bubble, settings.getBoolean(KEY_SECOND, false));
        else if (mode == 0) host.bubble(false, null, false);
        refresh();
        host.changed();
    }

    int mode() {
        if (settings.getInt(KEY_MODE, 0) == Compositor.INSTEAD) return Compositor.INSTEAD;
        return host.bubbles() ? Compositor.OVER : 0;
    }

    /**
     * From a shortcut or adb: the mode, and optionally "lens" (back, front or a lens key from the
     * list), "corner" (top_left, top_right, bottom_left, bottom_right) and "size" (small, medium,
     * large). Asks for the camera permission like the page does; runs {@code then} once it's on.
     */
    void fromIntent(int mode, Intent intent, Runnable then) {
        String lens = intent.getStringExtra("lens");
        if ("front".equals(lens) || "back".equals(lens)) settings.putBoolean(KEY_FRONT, "front".equals(lens));
        else if (lens != null) {
            for (com.miroir.core.Camera.Lens l : lenses()) {
                if (!l.key().equals(lens)) continue;
                settings.putBoolean(KEY_FRONT, l.front);
                settings.putString(l.front ? KEY_FRONT_LENS : KEY_BACK_LENS, lens);
            }
        }
        int corner = indexOf(intent.getStringExtra("corner"), "top_left", "top_right", "bottom_left", "bottom_right");
        if (corner >= 0) settings.putInt(KEY_CORNER, corner);
        int size = indexOf(intent.getStringExtra("size"), "small", "medium", "large");
        if (size >= 0) settings.putInt(KEY_SIZE, size);
        // Over the screen, they set the first bubble
        String bubble = ((corner >= 0 ? new String[]{"tl", "tr", "bl", "br"}[corner] : "") + " "
            + (size >= 0 ? new String[]{"small", "medium", "large"}[size] : "")).trim();
        String two = intent.getStringExtra("second");
        if ("true".equals(two)) MiroirService.tryBothAgain();
        if ("true".equals(two) || "false".equals(two)) settings.putBoolean(KEY_SECOND, "true".equals(two));
        int layout = indexOf(intent.getStringExtra("layout"), LAYOUTS);
        if (layout >= 0) settings.putInt(KEY_LAYOUT, layout);
        if ("true".equals(intent.getStringExtra("swap"))) settings.putBoolean(KEY_FRONT, !settings.getBoolean(KEY_FRONT, false));
        String turn = intent.getStringExtra("turn");
        if ("auto".equals(turn)) settings.putInt(KEY_TURN, -1);
        int fixed = indexOf(turn, "0", "90", "180", "270");
        if (fixed >= 0) settings.putInt(KEY_TURN, TURNS[fixed]);
        if (mode == 0) { setMode(0); return; }
        if (lenses().isEmpty()) {
            android.widget.Toast.makeText(activity, R.string.no_camera, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        host.askCamera(granted -> {
            if (!granted) {
                android.widget.Toast.makeText(activity, R.string.camera_denied, android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            setMode(mode, bubble.isEmpty() ? null : bubble);
            if (then != null) then.run();
        });
    }

    private static int indexOf(String value, String... names) {
        for (int i = 0; i < names.length; i++) if (names[i].equals(value)) return i;
        return -1;
    }

    private com.miroir.core.Camera.Lens lens(boolean isFront) {
        return com.miroir.core.Camera.find(lenses(), settings.getString(isFront ? KEY_FRONT_LENS : KEY_BACK_LENS, ""), isFront);
    }

    /** Its name on the page: wide, ultra wide, main or tele, by its field of view. */
    static int nameRes(com.miroir.core.Camera.Lens l) {
        if (l.zoom < .8f) return l.front ? R.string.lens_wide : R.string.lens_ultra_wide;
        if (l.zoom > 1.4f) return R.string.lens_tele;
        return R.string.lens_main;
    }

    private String lensName(com.miroir.core.Camera.Lens l) {
        return l == null ? "" : activity.getString(nameRes(l)) + " " + l.zoomLabel();
    }

    /** Settings list summary. */
    String summary() {
        int mode = mode();
        if (mode == 0) return activity.getString(R.string.camera_off);
        boolean isFront = settings.getBoolean(KEY_FRONT, false);
        return activity.getString(R.string.camera_summary,
            activity.getString(mode == Compositor.INSTEAD ? R.string.camera_instead : R.string.camera_over),
            activity.getString(isFront ? R.string.lens_front : R.string.lens_back) + " " + lensName(lens(isFront)));
    }

    void putExtras(Intent svc) {
        int mode = mode();
        // The permission can be taken away in Android's settings meanwhile
        if (mode != 0 && androidx.core.content.ContextCompat.checkSelfPermission(activity, android.Manifest.permission.CAMERA)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) mode = 0;
        boolean isFront = settings.getBoolean(KEY_FRONT, false);
        com.miroir.core.Camera.Lens l = mode != 0 ? lens(isFront) : null;
        svc.putExtra(MiroirService.EXTRA_CAMERA, mode);
        svc.putExtra(MiroirService.EXTRA_CAMERA_LENS, l != null ? l.key() : "");
        svc.putExtra(MiroirService.EXTRA_CAMERA_FRONT, isFront);
        svc.putExtra(MiroirService.EXTRA_CAMERA_CORNER, settings.getInt(KEY_CORNER, Compositor.BOTTOM_RIGHT));
        svc.putExtra(MiroirService.EXTRA_CAMERA_SIZE, settings.getInt(KEY_SIZE, Compositor.MEDIUM));
        svc.putExtra(MiroirService.EXTRA_CAMERA_TURN, settings.getInt(KEY_TURN, -1));
        // The second camera is the other side's chosen lens
        com.miroir.core.Camera.Lens other = mode != 0 && settings.getBoolean(KEY_SECOND, false) ? lens(!isFront) : null;
        svc.putExtra(MiroirService.EXTRA_CAMERA_LENS2, other != null && other.front != isFront ? other.key() : "");
        svc.putExtra(MiroirService.EXTRA_CAMERA_LAYOUT, settings.getInt(KEY_LAYOUT, Compositor.BUBBLE));
    }

    void refresh() {
        int mode = mode();
        setting = true;
        ((RadioButton) activity.findViewById(mode == Compositor.INSTEAD ? R.id.radio_camera_instead
            : mode == Compositor.OVER ? R.id.radio_camera_over : R.id.radio_camera_off)).setChecked(true);
        setting = false;
        ((TextView) activity.findViewById(R.id.tv_camera_hint)).setText(mode == Compositor.INSTEAD ? R.string.camera_instead_hint
            : mode == Compositor.OVER ? R.string.camera_over_hint : R.string.camera_off_hint);
        activity.findViewById(R.id.block_camera_options).setVisibility(mode != 0 ? View.VISIBLE : View.GONE);
        // Refused by this device: off, with the reason under the switch
        boolean refused = MiroirService.secondRefused();
        if (refused && settings.getBoolean(KEY_SECOND, false)) {
            settings.putBoolean(KEY_SECOND, false);
            host.changed();
        }
        activity.findViewById(R.id.tv_camera_second_refused).setVisibility(refused ? View.VISIBLE : View.GONE);
        boolean isFront = settings.getBoolean(KEY_FRONT, false);
        boolean two = settings.getBoolean(KEY_SECOND, false) && lens(!isFront) != null && lens(!isFront).front != isFront;
        int layout = settings.getInt(KEY_LAYOUT, Compositor.BUBBLE);
        setting = true;
        second.setChecked(settings.getBoolean(KEY_SECOND, false));
        setting = false;
        // The layouts are for the camera alone; over the screen, the two cameras are bubbles in two corners
        activity.findViewById(R.id.block_camera_layout).setVisibility(two && mode == Compositor.INSTEAD ? View.VISIBLE : View.GONE);
        activity.findViewById(R.id.tv_camera_second_hint).setVisibility(two ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 3; i++) {
            pick(layouts[i], i == layout);
            layouts[i].setTextColor(host.color(i == layout ? R.attr.appOnPrimary : R.attr.appText));
        }
        // Over the screen, each bubble is placed in the video composer
        boolean bubbles = mode == Compositor.INSTEAD && two && layout == Compositor.BUBBLE;
        activity.findViewById(R.id.block_camera_place).setVisibility(mode != 0 && bubbles ? View.VISIBLE : View.GONE);
        side(back, R.string.lens_back, lens(false), !isFront);
        side(front, R.string.lens_front, lens(true), isFront);
        int corner = settings.getInt(KEY_CORNER, Compositor.BOTTOM_RIGHT), size = settings.getInt(KEY_SIZE, Compositor.MEDIUM);
        for (int i = 0; i < 4; i++) {
            pick(corners[i], i == corner);
            corners[i].setImageTintList(ColorStateList.valueOf(host.color(i == corner ? R.attr.appOnPrimary : R.attr.appText)));
        }
        for (int i = 0; i < 3; i++) {
            pick(sizes[i], i == size);
            sizes[i].setTextColor(host.color(i == size ? R.attr.appOnPrimary : R.attr.appText));
        }
        int turn = settings.getInt(KEY_TURN, -1);
        pick(turnAuto, turn < 0);
        turnAuto.setTextColor(host.color(turn < 0 ? R.attr.appOnPrimary : R.attr.appText));
        for (int i = 0; i < 4; i++) {
            pick(turns[i], TURNS[i] == turn);
            turns[i].setTextColor(host.color(TURNS[i] == turn ? R.attr.appOnPrimary : R.attr.appText));
        }
    }

    private void side(Button b, int name, com.miroir.core.Camera.Lens l, boolean picked) {
        String lensName = lensName(l);
        b.setText(lensName.isEmpty() ? activity.getString(name) : activity.getString(R.string.lens_button, activity.getString(name), lensName));
        // "Back" alone would sound like the button that leaves the page
        String side = activity.getString(name == R.string.lens_front ? R.string.lenses_front : R.string.lenses_back);
        b.setContentDescription(lensName.isEmpty() ? side : side + ", " + lensName);
        // A side the phone has no camera on isn't offered
        b.setVisibility(l == null || l.front == (name == R.string.lens_front) ? View.VISIBLE : View.INVISIBLE);
        pick(b, picked);
        b.setTextColor(host.color(picked ? R.attr.appOnPrimary : R.attr.appText));
    }

    private void pick(View v, boolean picked) {
        v.setBackgroundColor(host.color(picked ? R.attr.appPrimary : R.attr.appSurfaceAlt));
        v.setSelected(picked);
    }

    /** Every lens on one side, in a sheet from the bottom. */
    private void showLenses(boolean isFront) {
        BottomSheetDialog sheet = new BottomSheetDialog(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        list.setPadding(pad, dp(8), pad, pad);
        list.setBackgroundColor(host.color(R.attr.appSurface));
        TextView title = new TextView(activity);
        title.setText(isFront ? R.string.lenses_front : R.string.lenses_back);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTextColor(host.color(R.attr.appText));
        title.setPadding(0, dp(8), 0, dp(12));
        ViewCompat.setAccessibilityHeading(title, true);
        list.addView(title);
        com.miroir.core.Camera.Lens chosen = lens(isFront);
        for (com.miroir.core.Camera.Lens l : lenses()) {
            if (l.front != isFront) continue;
            RadioButton row = new RadioButton(activity);
            String detail = l.aperture > 0 ? activity.getString(R.string.lens_detail, l.megapixels, l.aperture)
                : activity.getString(R.string.lens_mp, l.megapixels);
            row.setText(activity.getString(R.string.lens_button, lensName(l), detail));
            row.setTextColor(host.color(R.attr.appText));
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            row.setMinHeight(dp(64));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setChecked(chosen != null && chosen.key().equals(l.key()));
            row.setButtonTintList(ColorStateList.valueOf(host.color(R.attr.appPrimary)));
            row.setOnClickListener(v -> {
                settings.putString(isFront ? KEY_FRONT_LENS : KEY_BACK_LENS, l.key());
                settings.putBoolean(KEY_FRONT, isFront);
                sheet.dismiss();
                refresh();
                host.changed();
            });
            list.addView(row);
        }
        TextView note = new TextView(activity);
        note.setText(R.string.lenses_note);
        note.setTextColor(host.color(R.attr.appTextMuted));
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        note.setPadding(0, dp(12), 0, 0);
        list.addView(note);
        sheet.setContentView(list);
        sheet.show();
    }

    private int dp(int v) { return Math.round(v * activity.getResources().getDisplayMetrics().density); }
}
