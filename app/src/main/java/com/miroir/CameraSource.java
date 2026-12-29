package com.miroir;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.List;

/**
 * The top of the Picture page: the screen or a camera as the picture's source, and the lens a
 * camera and its bubbles use. A tap on Back or Front picks that side; a long press lists all its
 * lenses. The camera source follows how the phone is held; bubbles are mods of the video composer.
 */
final class CameraSource {

    interface Host {
        /** Asks for the camera permission, then runs {@code then} with the answer. */
        void askCamera(androidx.core.util.Consumer<Boolean> then);
        /** Something changed: send it to a running stream and refresh the summaries. */
        void changed();
        int color(int attr);
        /** A camera bubble is on in the video composer. */
        boolean bubbles();
        /** A bubble that's on shows the second camera. */
        boolean secondBubble();
        /**
         * Bubbles on (the first one, or a new one first in the chain) or all off. {@code value}: the
         * bubble's words to change ("tl", "large"), or null.
         */
        void bubble(boolean on, String value);
        /** The first bubble's words changed ("tl", "large"), on or off as it was; nothing without one. */
        void bubbleWords(String value);
        /** A turn step for the whole picture: 90, 180 or 270; 0 takes it away. */
        void turn(int degrees);
    }

    static final String KEY_MODE = "camera_mode", KEY_FRONT = "camera_front", KEY_BACK_LENS = "camera_lens_back",
        KEY_FRONT_LENS = "camera_lens_front";

    private final Activity activity;
    private final Settings settings;
    private final Host host;
    private final Button screen, camera, back, front;
    private List<com.miroir.core.Camera.Lens> lenses;

    CameraSource(Activity a, Settings settings, Host host) {
        this.activity = a;
        this.settings = settings;
        this.host = host;
        screen = a.findViewById(R.id.btn_source_screen);
        camera = a.findViewById(R.id.btn_source_camera);
        back = a.findViewById(R.id.btn_lens_back);
        front = a.findViewById(R.id.btn_lens_front);
        screen.setOnClickListener(v -> setCamera(false));
        camera.setOnClickListener(v -> {
            if (lenses().isEmpty()) {
                android.widget.Toast.makeText(a, R.string.no_camera, android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            host.askCamera(granted -> {
                if (granted) setCamera(true);
                else android.widget.Toast.makeText(a, R.string.camera_denied, android.widget.Toast.LENGTH_LONG).show();
            });
        });
        // With big text, two words side by side would break inside a word
        if (a.getResources().getConfiguration().fontScale >= 1.3f) {
            LinearLayout row = (LinearLayout) screen.getParent();
            row.setOrientation(LinearLayout.VERTICAL);
            for (Button b : new Button[]{screen, camera}) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = dp(6);
                b.setLayoutParams(lp);
            }
        }
        setUpSide(back, false);
        setUpSide(front, true);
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

    private void setCamera(boolean on) {
        settings.putInt(KEY_MODE, on ? Compositor.INSTEAD : 0);
        refresh();
        host.changed();
    }

    /** The camera as the source, the screen with bubbles of it, or neither: 0. */
    int mode() {
        if (settings.getInt(KEY_MODE, 0) == Compositor.INSTEAD) return Compositor.INSTEAD;
        return host.bubbles() ? Compositor.OVER : 0;
    }

    /**
     * From a shortcut or adb: {@link Compositor#INSTEAD} for the camera as the source, OVER for a
     * bubble over the screen, 0 for the screen alone. Optionally "lens" (back, front or a lens key
     * from the list), "corner" (top_left, top_right, bottom_left, bottom_right) and "size" (small,
     * medium, large) for the first bubble, "turn" (90, 180, 270; 0 or auto for none) for the
     * picture. Asks for the camera permission like the page does; runs {@code then} once it's on.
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
        int size = indexOf(intent.getStringExtra("size"), "small", "medium", "large");
        String bubble = ((corner >= 0 ? new String[]{"tl", "tr", "bl", "br"}[corner] : "") + " "
            + (size >= 0 ? new String[]{"small", "medium", "large"}[size] : "")).trim();
        if ("true".equals(intent.getStringExtra("swap"))) settings.putBoolean(KEY_FRONT, !settings.getBoolean(KEY_FRONT, false));
        String turn = intent.getStringExtra("turn");
        int fixed = indexOf(turn, "auto", "0", "90", "180", "270");
        if (fixed >= 0) host.turn(fixed < 2 ? 0 : (fixed - 1) * 90);
        // Over the screen, they set the bubble turned on below
        if (!bubble.isEmpty() && mode != Compositor.OVER) host.bubbleWords(bubble);
        if (mode == 0) { setMode(0, null); return; }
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

    /** Over the screen is a bubble in the video composer; the settings keep only the camera as the source. */
    private void setMode(int mode, String bubble) {
        settings.putInt(KEY_MODE, mode == Compositor.INSTEAD ? Compositor.INSTEAD : 0);
        if (mode == Compositor.OVER) host.bubble(true, bubble);
        else if (mode == 0) host.bubble(false, null);
        refresh();
        host.changed();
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

    /** The source's name, first in the Picture row's summary. */
    String summary() {
        return activity.getString(settings.getInt(KEY_MODE, 0) == Compositor.INSTEAD ? R.string.source_camera : R.string.source_screen);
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
        // The second camera is the other side's chosen lens, opened only for a bubble of it
        com.miroir.core.Camera.Lens other = mode != 0 && host.secondBubble() ? lens(!isFront) : null;
        svc.putExtra(MiroirService.EXTRA_CAMERA_LENS2, other != null && other.front != isFront ? other.key() : "");
    }

    void refresh() {
        boolean isCamera = settings.getInt(KEY_MODE, 0) == Compositor.INSTEAD;
        side(screen, !isCamera);
        side(camera, isCamera);
        activity.findViewById(R.id.tv_source_hint).setVisibility(isCamera ? View.VISIBLE : View.GONE);
        // The camera source's lens; bubbles keep the one picked last
        activity.findViewById(R.id.block_lens).setVisibility(isCamera ? View.VISIBLE : View.GONE);
        boolean isFront = settings.getBoolean(KEY_FRONT, false);
        lensButton(back, R.string.lens_back, lens(false), !isFront);
        lensButton(front, R.string.lens_front, lens(true), isFront);
    }

    private void lensButton(Button b, int name, com.miroir.core.Camera.Lens l, boolean picked) {
        String lensName = lensName(l);
        b.setText(lensName.isEmpty() ? activity.getString(name) : activity.getString(R.string.lens_button, activity.getString(name), lensName));
        // "Back" alone would sound like the button that leaves the page
        String side = activity.getString(name == R.string.lens_front ? R.string.lenses_front : R.string.lenses_back);
        b.setContentDescription(lensName.isEmpty() ? side : side + ", " + lensName);
        // A side the phone has no camera on isn't offered
        b.setVisibility(l == null || l.front == (name == R.string.lens_front) ? View.VISIBLE : View.INVISIBLE);
        side(b, picked);
    }

    private void side(Button b, boolean picked) {
        b.setBackgroundColor(host.color(picked ? R.attr.appPrimary : R.attr.appSurfaceAlt));
        b.setSelected(picked);
        b.setTextColor(host.color(picked ? R.attr.appOnPrimary : R.attr.appText));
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
