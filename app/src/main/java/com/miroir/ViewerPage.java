package com.miroir;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.text.TextUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The page browsers get: assets/viewer.html filled in with the PIN and its strings. It's in the
 * phone's language unless the viewer picked another one on the page (kept in a cookie).
 */
final class ViewerPage {

    /** Languages the app is translated into, as BCP 47 tags; the first is the fallback. */
    static final String[] LANGUAGES = {
        "en", "fr", "de", "es", "it", "pt-BR", "nl", "pl", "ru", "uk", "tr", "zh-CN", "ja", "ko"};
    /** Each language's name in itself, for the picker on the page. */
    static final String[] LANGUAGE_NAMES = {
        "English", "Français", "Deutsch", "Español", "Italiano", "Português (Brasil)", "Nederlands",
        "Polski", "Русский", "Українська", "Türkçe", "简体中文", "日本語", "한국어"};

    /** Cookie the page sets when the viewer picks a language. */
    static final String COOKIE = "miroir_lang";

    // Listed explicitly so resource shrinking keeps them
    private static final int[] STRINGS = {
        R.string.viewer_short_recents, R.string.viewer_more, R.string.viewer_short_control,
        R.string.viewer_short_control_stop, R.string.viewer_short_sound, R.string.viewer_short_snapshot,
        R.string.viewer_bonjour, R.string.viewer_connecting, R.string.viewer_live, R.string.viewer_slow,
        R.string.viewer_timed_out, R.string.viewer_reconnecting, R.string.viewer_retry_in,
        R.string.viewer_connection_lost, R.string.viewer_restarted, R.string.viewer_paused,
        R.string.viewer_paused_body, R.string.viewer_screen_off, R.string.viewer_screen_off_body, R.string.viewer_unsupported_short, R.string.viewer_unsupported_title,
        R.string.viewer_unsupported_h264, R.string.viewer_hevc_stills, R.string.viewer_fps_unit,
        R.string.viewer_viewers_hint, R.string.viewer_mute,
        R.string.viewer_unmute, R.string.viewer_no_sound, R.string.viewer_sound_blocked,
        R.string.viewer_sound_off_in_app, R.string.viewer_sound_only, R.string.viewer_sound_only_body, R.string.viewer_pip, R.string.viewer_paused_here, R.string.viewer_paused_here_body, R.string.viewer_sound_needs_android10, R.string.viewer_snapshot,
        R.string.viewer_snapshot_saved, R.string.viewer_settings, R.string.viewer_sound_delay,
        R.string.viewer_delay_low, R.string.viewer_delay_normal, R.string.viewer_delay_steady,
        R.string.viewer_delay_buffered, R.string.viewer_keep_on, R.string.viewer_diagnostics,
        R.string.viewer_letter_keys, R.string.viewer_picture,
        R.string.viewer_no_events, R.string.viewer_errors, R.string.viewer_warnings,
        R.string.viewer_fullscreen, R.string.viewer_exit_fullscreen, R.string.viewer_fullscreen_error,
        R.string.viewer_close, R.string.viewer_language, R.string.viewer_lang_phone,
        R.string.viewer_control, R.string.viewer_control_stop, R.string.viewer_control_ask,
        R.string.viewer_control_denied, R.string.viewer_control_no_answer, R.string.viewer_control_busy,
        R.string.viewer_control_blocked, R.string.viewer_control_ended, R.string.viewer_control_unavailable,
        R.string.viewer_control_http, R.string.viewer_back, R.string.viewer_home,
        R.string.viewer_recents, R.string.viewer_notifications, R.string.viewer_volume_up,
        R.string.viewer_volume_down, R.string.viewer_keyboard, R.string.viewer_typing,
        R.string.viewer_rotate, R.string.viewer_screen, R.string.viewer_power, R.string.viewer_power_confirm,
        R.string.viewer_copied, R.string.viewer_copied_here, R.string.viewer_copy,
        R.string.viewer_why_disabled, R.string.viewer_why_permission, R.string.viewer_why_partial,
        R.string.viewer_why_debugging_off, R.string.viewer_why_connecting, R.string.viewer_why_not_found,
        R.string.viewer_why_unpaired, R.string.viewer_why_unsupported, R.string.viewer_why_framed,
        R.string.viewer_why_paused,
        R.string.viewer_last_minute,
        R.string.viewer_graph_fps,
        R.string.viewer_graph_latency,
        R.string.viewer_graph_data,
        R.string.viewer_graph_auto,
        R.string.viewer_target,
        R.string.viewer_per_frame,
        R.string.viewer_on,
        R.string.viewer_off,
        R.string.viewer_w_quality,
        R.string.viewer_w_size,
        R.string.viewer_w_fps,
        R.string.viewer_w_busy,
        R.string.viewer_stream,
        R.string.viewer_this_browser,
        R.string.viewer_phone,
        R.string.viewer_events,
        R.string.viewer_stream_size,
        R.string.viewer_phone_screen,
        R.string.viewer_video,
        R.string.viewer_sound,
        R.string.viewer_session,
        R.string.viewer_viewers,
        R.string.viewer_locked,
        R.string.viewer_player,
        R.string.viewer_dropped,
        R.string.viewer_network,
        R.string.viewer_reconnects,
        R.string.viewer_open_for,
        R.string.viewer_battery,
        R.string.viewer_charging,
        R.string.viewer_temperature,
        R.string.viewer_heat,
        R.string.viewer_heat_ok,
        R.string.viewer_heat_warm,
        R.string.viewer_heat_hot,
        R.string.viewer_wifi,
        R.string.viewer_link,
        R.string.viewer_address,
        R.string.viewer_phone_private,
        R.string.viewer_watching, R.string.viewer_you, R.string.viewer_has_control, R.string.viewer_via,
        R.string.viewer_camera, R.string.viewer_cam_torch, R.string.viewer_cam_no_torch, R.string.viewer_cam_focus,
        R.string.viewer_cam_pause, R.string.viewer_cam_swap, R.string.viewer_cam_zoom, R.string.viewer_cam_zoom_in,
        R.string.viewer_cam_zoom_out, R.string.viewer_cam_restart, R.string.viewer_cam_restart_confirm,
        R.string.viewer_remote, R.string.viewer_tv_remote, R.string.viewer_play_pause,
        R.string.viewer_dpad_up, R.string.viewer_dpad_down, R.string.viewer_dpad_left, R.string.viewer_dpad_right,
        R.string.viewer_vr, R.string.viewer_vr_flat, R.string.viewer_vr_lens, R.string.viewer_vr_size, R.string.viewer_vr_eyes,
        R.string.viewer_vr_exit, R.string.viewer_vr_tip, R.string.viewer_vr_none,
    };

    private final Context ctx;
    private volatile String template;
    private final Map<String, String> stringsByLanguage = new ConcurrentHashMap<>();

    ViewerPage(Context ctx) { this.ctx = ctx; }

    /** What render() depends on: equal keys give the same page. */
    String key(String pin, String choice) {
        String picked = matchLanguage(choice);
        return pin + '\n' + picked + '\n' + (picked != null ? picked : phoneLanguage());
    }

    /** {@code choice} is the language the viewer picked, or null to follow the phone. */
    String render(String pin, String choice) throws IOException {
        String picked = matchLanguage(choice);
        String lang = picked != null ? picked : phoneLanguage();
        return template()
            .replace("{{LANG}}", lang)
            .replace("{{PIN}}", jsStringLiteral(pin))
            .replace("{{LANG_CHOICE}}", jsStringLiteral(picked))
            .replace("{{LANGS}}", languageList())
            .replace("{{I18N}}", strings(lang));
    }

    /**
     * The page that asks for the PIN. {@code langParam} is the ?lang= of the address, kept for
     * the next page; {@code blockedMinutes} above 0 means no more tries for that long.
     */
    String renderLogin(String choice, String langParam, boolean wrongPin, int blockedMinutes) throws IOException {
        String picked = matchLanguage(choice);
        String lang = picked != null ? picked : phoneLanguage();
        Resources res = resources(lang);
        String kept = matchLanguage(langParam);
        String error = blockedMinutes > 0 ? res.getString(R.string.login_blocked, blockedMinutes)
            : wrongPin ? res.getString(R.string.login_wrong) : "";
        return readAsset("login.html")
            .replace("{{LANG}}", lang)
            .replace("{{TITLE}}", TextUtils.htmlEncode(res.getString(R.string.login_title)))
            .replace("{{HINT}}", TextUtils.htmlEncode(res.getString(R.string.login_hint)))
            .replace("{{BUTTON}}", TextUtils.htmlEncode(res.getString(R.string.login_button)))
            .replace("{{ERROR}}", TextUtils.htmlEncode(error))
            .replace("{{DISABLED}}", blockedMinutes > 0 ? "disabled" : "")
            .replace("{{LANG_FIELD}}", kept != null ? "<input type=\"hidden\" name=\"lang\" value=\"" + kept + "\">" : "");
    }

    /** The app's language, which follows the phone (or Android 13+'s per-app setting). */
    @SuppressWarnings("deprecation")
    private String phoneLanguage() {
        Configuration conf = ctx.getResources().getConfiguration();
        Locale locale = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N
            ? conf.getLocales().get(0) : conf.locale;
        String lang = locale != null ? matchLanguage(locale.toLanguageTag()) : null;
        return lang != null ? lang : LANGUAGES[0];
    }

    private static String languageList() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < LANGUAGES.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('[').append(jsonString(LANGUAGES[i])).append(',').append(jsonString(LANGUAGE_NAMES[i])).append(']');
        }
        return sb.append(']').toString();
    }

    private String template() throws IOException {
        String t = template;
        if (t == null) template = t = readAsset("viewer.html");
        return t;
    }

    private String readAsset(String name) throws IOException {
        try (InputStream in = ctx.getAssets().open(name)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream(48 * 1024);
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
            return buf.toString("UTF-8");
        }
    }

    private Resources resources(String lang) {
        Configuration conf = new Configuration(ctx.getResources().getConfiguration());
        conf.setLocale(Locale.forLanguageTag(lang));
        return ctx.createConfigurationContext(conf).getResources();
    }

    /** The viewer strings in {@code lang} as a JSON object, keys without the "viewer_" prefix. */
    private String strings(String lang) {
        String cached = stringsByLanguage.get(lang);
        if (cached != null) return cached;
        Resources res = resources(lang);
        StringBuilder sb = new StringBuilder("{");
        for (int id : STRINGS) {
            if (sb.length() > 1) sb.append(',');
            String key = res.getResourceEntryName(id).substring("viewer_".length());
            sb.append(jsonString(key)).append(':').append(jsonString(res.getString(id)));
        }
        String json = sb.append('}').toString();
        stringsByLanguage.put(lang, json);
        return json;
    }

    /**
     * The supported language for a tag: exact (pt-BR), then by language alone (pt-PT gets
     * pt-BR, zh-Hans-CN gets zh-CN). Null when unsupported or empty.
     */
    static String matchLanguage(String tag) {
        if (tag == null || tag.trim().isEmpty()) return null;
        tag = tag.trim().replace('_', '-');
        for (String l : LANGUAGES) if (l.equalsIgnoreCase(tag)) return l;
        String primary = tag.split("-")[0];
        for (String l : LANGUAGES) if (l.split("-")[0].equalsIgnoreCase(primary)) return l;
        return null;
    }

    /** The value of cookie {@code name} in a Cookie header, or null. */
    static String cookie(String header, String name) {
        if (header == null) return null;
        for (String part : header.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0 && part.substring(0, eq).trim().equals(name)) return part.substring(eq + 1).trim();
        }
        return null;
    }

    static String jsStringLiteral(String s) {
        if (s == null) s = "";
        StringBuilder sb = new StringBuilder("'");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' || c == '\'') sb.append('\\');
            sb.append(c);
        }
        return sb.append('\'').toString();
    }

    /** JSON string that is also safe inside a script element (no raw "<"). */
    static String jsonString(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '<':  sb.append("\\u003c"); break;
                default:
                    if (c < 0x20 || c == ' ' || c == ' ') sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }
}
