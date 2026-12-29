package com.miroir;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.miroir.core.Module;
import com.miroir.core.Setting;
import com.miroir.core.Target;
import com.miroir.core.Words;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws a target's page from what its module declares ({@link Setting}), built in or plugin
 * alike: switches, texts with an example and a check, secrets, status lines and the shared Who
 * can watch block. A row named by its declaration gets that view id, so the app's code finds it.
 */
final class TargetPage {
    private TargetPage() {}

    /** Every module's page whose body the layout has ("body_" and its id). */
    @SuppressLint("DiscouragedApi")
    static void drawAll(Activity a) {
        for (Module m : com.miroir.core.Modules.all()) {
            if (m.settings().isEmpty()) continue;
            int id = a.getResources().getIdentifier("body_" + m.id(), "id", a.getPackageName());
            ViewGroup body = id != 0 ? a.findViewById(id) : null;
            if (body != null && body.getChildCount() == 0) draw(a, body, m, m.settings());
        }
    }

    /** Draws {@code decl} into {@code body}; returns each row's view by its setting's key. */
    static Map<String, View> draw(Activity a, ViewGroup body, Module m, List<Setting> decl) {
        Map<String, View> views = new LinkedHashMap<>();
        Setting before = null;
        int lastField = -1;
        for (int i = 0; i < decl.size(); i++) if (decl.get(i).kind == Setting.Kind.TEXT || decl.get(i).kind == Setting.Kind.SECRET) lastField = i;
        for (int i = 0; i < decl.size(); i++) {
            Setting s = decl.get(i);
            boolean afterSwitch = before != null && before.kind == Setting.Kind.SWITCH;
            switch (s.kind) {
                case SWITCH: {
                    View row = a.getLayoutInflater().inflate(R.layout.item_setting_switch, body, false);
                    TextView label = row.findViewById(R.id.setting_label), hint = row.findViewById(R.id.setting_hint);
                    View toggle = row.findViewById(R.id.setting_switch);
                    toggle.setId(id(a, s.view));
                    label.setId(View.NO_ID);
                    hint.setId(View.NO_ID);
                    label.setText(s.title != null ? Words.get(a, s.title) : m instanceof Target ? ((Target) m).title(a) : m.label());
                    label.setLabelFor(toggle.getId());
                    if (s.hint != null) hint.setText(Words.get(a, s.hint)); else hint.setVisibility(View.GONE);
                    body.addView(row);
                    views.put(s.key, toggle);
                    break;
                }
                case TEXT: case SECRET: {
                    View row = a.getLayoutInflater().inflate(R.layout.item_setting_text, body, false);
                    TextView label = row.findViewById(R.id.setting_label);
                    EditText field = row.findViewById(R.id.setting_field);
                    // Rows straight into the card, as the hand-made ones were
                    ((ViewGroup) row).removeAllViews();
                    field.setId(id(a, s.view));
                    label.setId(View.NO_ID);
                    label.setText(Words.get(a, s.title));
                    label.setLabelFor(field.getId());
                    if (!afterSwitch) margin(label, 6);
                    if (s.example != null) field.setHint(Words.get(a, s.example));
                    if (s.kind == Setting.Kind.SECRET) {
                        // Shown as dots once typed, as every key and token
                        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                    }
                    field.setImeOptions(i == lastField ? EditorInfo.IME_ACTION_DONE : EditorInfo.IME_ACTION_NEXT);
                    if (!s.schemes.isEmpty()) check(a, field, s);
                    body.addView(label);
                    body.addView(field);
                    views.put(s.key, field);
                    break;
                }
                case STATUS: {
                    if (s.group != null) {
                        ViewGroup group = (ViewGroup) a.getLayoutInflater().inflate(R.layout.item_setting_group, body, false);
                        group.setId(id(a, s.group));
                        TextView above = group.findViewById(R.id.setting_above), line = group.findViewById(R.id.setting_status),
                            below = group.findViewById(R.id.setting_below);
                        above.setId(View.NO_ID);
                        below.setId(View.NO_ID);
                        line.setId(id(a, s.view));
                        if (s.above != null) above.setText(Words.get(a, s.above)); else above.setVisibility(View.GONE);
                        if (s.below != null) below.setText(Words.get(a, s.below)); else below.setVisibility(View.GONE);
                        body.addView(group);
                        views.put(s.key, line);
                        break;
                    }
                    TextView line = (TextView) a.getLayoutInflater().inflate(R.layout.item_setting_status, body, false);
                    line.setId(id(a, s.view));
                    if (afterSwitch) {
                        // Under the switch: shown while it's on
                        line.setVisibility(View.GONE);
                    } else {
                        margin(line, 6);
                        line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                    }
                    if (s.mono) {
                        line.setTypeface(Typeface.MONOSPACE);
                        line.setTextIsSelectable(true);
                    }
                    body.addView(line);
                    views.put(s.key, line);
                    break;
                }
                case WHO: {
                    // Beside the card, where the shared block moves while this page shows
                    LinearLayout slot = new LinearLayout(a);
                    slot.setOrientation(LinearLayout.VERTICAL);
                    slot.setId(id(a, s.view));
                    View card = (View) body.getParent();
                    ViewGroup section = (ViewGroup) card.getParent();
                    section.addView(slot, section.indexOfChild(card) + 1,
                        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    views.put(s.key, slot);
                    break;
                }
                default: {
                    // A choice or a level: its name over a field that takes the value as typed
                    View row = a.getLayoutInflater().inflate(R.layout.item_setting_text, body, false);
                    TextView label = row.findViewById(R.id.setting_label);
                    EditText field = row.findViewById(R.id.setting_field);
                    ((ViewGroup) row).removeAllViews();
                    field.setId(id(a, s.view));
                    label.setId(View.NO_ID);
                    label.setText(Words.get(a, s.title));
                    label.setLabelFor(field.getId());
                    field.setInputType(s.kind == Setting.Kind.LEVEL ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED : InputType.TYPE_CLASS_TEXT);
                    if (s.kind == Setting.Kind.SELECT) field.setHint(android.text.TextUtils.join(", ", s.options));
                    else field.setHint(s.min + " \u2013 " + s.max);
                    body.addView(label);
                    body.addView(field);
                    views.put(s.key, field);
                }
            }
            before = s;
        }
        return views;
    }

    /** The id a declaration names, or a new one. */
    @SuppressLint("DiscouragedApi")
    private static int id(Activity a, String name) {
        int id = name != null ? a.getResources().getIdentifier(name, "id", a.getPackageName()) : 0;
        return id != 0 ? id : View.generateViewId();
    }

    private static void margin(View v, int dp) {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
        lp.topMargin = Math.round(dp * v.getResources().getDisplayMetrics().density);
        v.setLayoutParams(lp);
    }

    /** Says what a text must start with, as it's typed. */
    private static void check(Activity a, EditText field, Setting s) {
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence c, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable e) {
                String t = e.toString().trim();
                field.setError(s.takes(t) ? null : a.getString(R.string.setting_starts_with, android.text.TextUtils.join(", ", s.schemes)));
            }
        });
    }
}
