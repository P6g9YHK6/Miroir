package com.miroir;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.SwitchCompat;

import com.miroir.core.Push;

import java.util.Locale;

/** WHIP's page, as RTMP's: on with the stream, the server's URL and token, and how it goes. */
final class WhipPage {
    interface Host {
        /** Something changed: send it to a running stream and refresh the summaries. */
        void changed();

        /** {@code b} turns off the last target on: it goes back on. */
        boolean last(android.widget.CompoundButton b);

        /** A push's state in words, as on RTMP's page. */
        String state(Push p);
    }

    private final Activity activity;
    private final Settings settings;
    private final Host host;
    private final SwitchCompat toggle;
    private final EditText url, token;
    private final TextView status;
    private boolean on;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh();
            if (on && !activity.isFinishing()) status.postDelayed(this, 1000);
        }
    };

    WhipPage(Activity a, Settings settings, Host host) {
        this.activity = a;
        this.settings = settings;
        this.host = host;
        toggle = a.findViewById(R.id.switch_whip);
        url = a.findViewById(R.id.edit_whip_url);
        token = a.findViewById(R.id.edit_whip_token);
        status = a.findViewById(R.id.tv_whip_status);
        on = settings.getBoolean(Settings.KEY_WHIP, false);
        toggle.setChecked(on);
        url.setText(settings.getString(Settings.KEY_WHIP_URL, ""));
        token.setText(settings.getString(Settings.KEY_WHIP_TOKEN, ""));
        toggle.setOnCheckedChangeListener((b, checked) -> {
            if (checked) save();
            if (checked && !urlOk(settings.getString(Settings.KEY_WHIP_URL, ""))) {
                b.post(() -> b.setChecked(false));
                Toast.makeText(activity, R.string.whip_no_url, Toast.LENGTH_SHORT).show();
                return;
            }
            if (!checked && host.last(b)) return;
            on = checked;
            settings.putBoolean(Settings.KEY_WHIP, checked);
            refresh();
            host.changed();
        });
        // Taken when typing ends, not at each letter: every change connects again
        for (EditText e : new EditText[]{url, token}) {
            e.setOnFocusChangeListener((v, focus) -> { if (!focus) save(); });
            e.setOnEditorActionListener((v, action, event) -> {
                if (action == EditorInfo.IME_ACTION_DONE || action == EditorInfo.IME_ACTION_NEXT) save();
                return false;
            });
        }
        refresh();
    }

    static boolean urlOk(String u) {
        String l = u.toLowerCase(Locale.ROOT);
        return (l.startsWith("http://") || l.startsWith("https://")) && android.net.Uri.parse(u).getHost() != null;
    }

    boolean on() { return on; }

    /** Its state follows the push each second while it's on. */
    void watch() {
        status.removeCallbacks(tick);
        status.post(tick);
    }

    private void save() {
        String u = url.getText().toString().trim(), t = token.getText().toString().trim();
        if (u.equals(settings.getString(Settings.KEY_WHIP_URL, "")) && t.equals(settings.getString(Settings.KEY_WHIP_TOKEN, ""))) return;
        settings.putString(Settings.KEY_WHIP_URL, u);
        settings.putString(Settings.KEY_WHIP_TOKEN, t);
        refresh();
        if (on) host.changed();
    }

    void putExtras(Intent svc) {
        svc.putExtra(MiroirService.EXTRA_WHIP, on);
        svc.putExtra(MiroirService.EXTRA_WHIP_URL, settings.getString(Settings.KEY_WHIP_URL, ""));
        svc.putExtra(MiroirService.EXTRA_WHIP_TOKEN, settings.getString(Settings.KEY_WHIP_TOKEN, ""));
    }

    /** A setting from com.miroir.SET: {@code raw} as given, the URL and token keep their case. */
    boolean set(String key, String raw) {
        String v = raw == null ? "" : raw.trim();
        switch (key) {
            case Settings.KEY_WHIP: {
                String b = v.toLowerCase(Locale.ROOT);
                if (!b.equals("true") && !b.equals("false")) return false;
                if (b.equals("true") && !urlOk(settings.getString(Settings.KEY_WHIP_URL, ""))) return false;
                toggle.setChecked(b.equals("true"));
                return true;
            }
            case Settings.KEY_WHIP_URL:
                if (!v.isEmpty() && !urlOk(v)) return false;
                url.setText(v);
                save();
                return true;
            case Settings.KEY_WHIP_TOKEN:
                token.setText(v);
                save();
                return true;
            default:
                return false;
        }
    }

    /** For its row: on and its state, or off. */
    String summary(String onText, String offText) {
        return on ? activity.getString(R.string.summary_pair, onText, host.state(MiroirService.whip())) : offText;
    }

    /** Under the fields while it's on: how it goes, and a word when the sound can't go. */
    void refresh() {
        status.removeCallbacks(tick);
        String text = host.state(MiroirService.whip());
        if (settings.getBoolean(Settings.KEY_AUDIO_ENABLED, true)
            && !MiroirService.CODEC_OPUS.equals(settings.getString(Settings.KEY_AUDIO_CODEC, MiroirService.CODEC_PCM))) {
            text = text + "\n" + activity.getString(R.string.whip_no_opus);
        }
        if (!text.contentEquals(status.getText())) status.setText(text);
        status.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) status.postDelayed(tick, 1000);
    }
}
