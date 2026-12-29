package com.miroir;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.SwitchCompat;

import com.miroir.core.Push;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Push targets from plugins (SRT...): a row each under RTMP and WHIP, opening a page drawn from
 * what the push declares, as RTMP's is ({@link TargetPage}). Kept as push_&lt;id&gt;,
 * push_&lt;id&gt;_url and push_&lt;id&gt;_key, which adb sets too.
 */
final class PushPage {
    /** These have their own pages */
    private static final List<String> OWN_PAGE = Arrays.asList("rtmp", "whip");

    interface Host {
        void changed();

        String state(Push p);

        /** Shows the push page, just drawn, under {@code title}. */
        void open(String title);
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
        if (shown != null && status != null) status.setText(host.state(shown));
        for (int i = 0; i < pushes.size(); i++) {
            Push p = pushes.get(i);
            summaries.get(i).setText(on(p) ? activity.getString(R.string.summary_pair, activity.getString(R.string.control_on), host.state(p))
                : activity.getString(R.string.control_off));
        }
    }

    /** The push whose page is drawn, and its status line */
    private Push shown;
    private TextView status;

    private void open(Push p) {
        ViewGroup body = activity.findViewById(R.id.body_push);
        body.removeAllViews();
        shown = p;
        status = null;
        java.util.Map<String, View> views = TargetPage.draw(activity, body, p, p.settings());
        for (com.miroir.core.Setting s : p.settings()) {
            View v = views.get(s.key);
            switch (s.kind) {
                case SWITCH: {
                    SwitchCompat toggle = (SwitchCompat) v;
                    toggle.setChecked(settings.getBoolean(s.key, false));
                    toggle.setOnCheckedChangeListener((b, on) -> {
                        if (on && url(p).isEmpty()) {
                            // Nowhere to send it yet
                            b.setChecked(false);
                            Toast.makeText(activity, R.string.rtmp_url_label, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        settings.putBoolean(s.key, on);
                        refresh();
                        host.changed();
                    });
                    break;
                }
                case STATUS:
                    status = (TextView) v;
                    break;
                case WHO:
                    break;
                default: {
                    EditText field = (EditText) v;
                    field.setText(settings.getString(s.key, ""));
                    field.addTextChangedListener(new android.text.TextWatcher() {
                        @Override public void beforeTextChanged(CharSequence c, int a, int b, int n) {}
                        @Override public void onTextChanged(CharSequence c, int a, int b, int n) {}
                        @Override public void afterTextChanged(android.text.Editable e) {
                            // As typed: keys tell capitals apart
                            settings.putString(s.key, e.toString().trim());
                            refresh();
                            host.changed();
                        }
                    });
                }
            }
        }
        refresh();
        host.open(p.title(activity));
    }

    /** For the service. */
    static void put(Intent svc, PushPage page) { svc.putExtra(MiroirService.EXTRA_PUSHES, page == null ? "{}" : page.json()); }
}
