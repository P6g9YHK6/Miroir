package com.miroir;

import android.app.Activity;
import android.content.Intent;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;

import com.miroir.core.Push;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Push targets with no page of their own (SRT and others from plugins): a row each under
 * RTMP and WHIP, set in a dialog with a switch, the server's address and a key. Kept as
 * push_&lt;id&gt;, push_&lt;id&gt;_url and push_&lt;id&gt;_key, which adb sets too.
 */
final class PushPage {
    /** These have their own pages */
    private static final List<String> OWN_PAGE = Arrays.asList("rtmp", "whip");

    interface Host {
        void changed();

        String state(Push p);
    }

    private final Activity activity;
    private final Settings settings;
    private final Host host;
    private final List<Push> pushes = new ArrayList<>();
    private final List<TextView> summaries = new ArrayList<>();

    PushPage(Activity activity, Settings settings, Host host, View after) {
        this.activity = activity;
        this.settings = settings;
        this.host = host;
        for (Push p : MiroirService.pushTargets()) if (!OWN_PAGE.contains(p.id())) pushes.add(p);
        ViewGroup list = (ViewGroup) after.getParent();
        int at = list.indexOfChild(after) + 1;
        for (Push p : pushes) {
            View row = activity.getLayoutInflater().inflate(R.layout.item_push_target, list, false);
            ((TextView) row.findViewById(R.id.push_title)).setText(p.title(activity));
            summaries.add(row.findViewById(R.id.push_summary));
            row.setOnClickListener(v -> open(p));
            list.addView(row, at++);
        }
        refresh();
    }

    static boolean handles(String key) { return key.startsWith("push_"); }

    boolean on(Push p) { return settings.getBoolean("push_" + p.id(), false) && !url(p).isEmpty(); }

    private String url(Push p) { return settings.getString("push_" + p.id() + "_url", ""); }

    private String key(Push p) { return settings.getString("push_" + p.id() + "_key", ""); }

    List<String> namesOn() {
        List<String> out = new ArrayList<>();
        for (Push p : pushes) if (on(p)) out.add(p.title(activity));
        return out;
    }

    int countOn() {
        int n = 0;
        for (Push p : pushes) if (on(p)) n++;
        return n;
    }

    /** What the stream gets: each push's switch, address and key, by id. */
    String json() {
        JSONObject o = new JSONObject();
        try {
            for (Push p : pushes) {
                o.put(p.id(), new JSONObject().put("on", on(p)).put("url", url(p)).put("key", key(p)));
            }
        } catch (JSONException e) {
            return "{}";
        }
        return o.toString();
    }

    /** From adb: push_&lt;id&gt; (on or off), push_&lt;id&gt;_url, push_&lt;id&gt;_key. False for one it doesn't know. */
    boolean set(String key, String raw) {
        for (Push p : pushes) {
            String base = "push_" + p.id();
            String v = raw == null ? "" : raw.trim();
            if (key.equals(base + "_url") || key.equals(base + "_key")) {
                // As typed: keys tell capitals apart
                settings.putString(key, v);
            } else if (key.equals(base)) {
                if (!v.equalsIgnoreCase("true") && !v.equalsIgnoreCase("false")) return false;
                boolean b = Boolean.parseBoolean(v.toLowerCase(java.util.Locale.ROOT));
                if (b && url(p).isEmpty()) return false;
                settings.putBoolean(base, b);
            } else {
                continue;
            }
            refresh();
            host.changed();
            return true;
        }
        return false;
    }

    void refresh() {
        for (int i = 0; i < pushes.size(); i++) {
            Push p = pushes.get(i);
            summaries.get(i).setText(on(p) ? activity.getString(R.string.summary_pair, activity.getString(R.string.control_on), host.state(p))
                : activity.getString(R.string.control_off));
        }
    }

    private void open(Push p) {
        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        SwitchCompat toggle = new SwitchCompat(activity);
        toggle.setText(R.string.rtmp_with_stream);
        toggle.setChecked(settings.getBoolean("push_" + p.id(), false));
        EditText url = field(R.string.rtmp_url_label, url(p), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText key = field(R.string.rtmp_key_label, key(p), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        TextView state = new TextView(activity);
        state.setText(host.state(p));
        box.addView(toggle);
        box.addView(url);
        box.addView(key);
        box.addView(state);
        new AlertDialog.Builder(activity)
            .setTitle(p.title(activity))
            .setView(box)
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                settings.putString("push_" + p.id() + "_url", url.getText().toString().trim());
                settings.putString("push_" + p.id() + "_key", key.getText().toString().trim());
                settings.putBoolean("push_" + p.id(), toggle.isChecked());
                refresh();
                host.changed();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private EditText field(int hint, String text, int type) {
        EditText e = new EditText(activity);
        e.setHint(hint);
        e.setText(text);
        e.setInputType(type);
        e.setSingleLine(true);
        return e;
    }

    /** For the service. */
    static void put(Intent svc, PushPage page) { svc.putExtra(MiroirService.EXTRA_PUSHES, page == null ? "{}" : page.json()); }
}
