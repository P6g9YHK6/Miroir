package com.miroir;

import android.content.Context;
import android.content.SharedPreferences;

/** Thin wrapper around SharedPreferences so app settings survive across sessions. */
public class Settings {

    private static final String PREFS_NAME = "miroir_settings";

    public static final String KEY_QUALITY             = "quality";
    public static final String KEY_AUTO_QUALITY        = "auto_quality";
    public static final String KEY_AUTO_LOCKS          = "auto_locks";
    public static final String KEY_FIT_VIEWER          = "fit_viewer";
    public static final String KEY_SHARE_DIAGNOSTICS   = "share_diagnostics";
    // Lets com.miroir.SET change the PIN, HTTPS and the rest of the protection. Only from the app
    public static final String KEY_ADB_PROTECTION      = "adb_protection";
    public static final String KEY_FPS                 = "fps";
    // Below one frame a second, typed in for e-ink viewers: the time between frames, 0 when KEY_FPS rules
    public static final String KEY_FRAME_MS            = "frame_ms";
    // The H.264 profile asked of the encoder: one of VideoCodec.PROFILES
    public static final String KEY_H264_PROFILE        = "h264_profile";
    public static final String KEY_AUDIO_ENABLED        = "audio_enabled";
    public static final String KEY_AUDIO_SAMPLE_RATE    = "audio_sample_rate";
    public static final String KEY_AUDIO_CHANNELS       = "audio_channels";
    public static final String KEY_AUDIO_ENCODING       = "audio_encoding";
    public static final String KEY_PORT                 = "port";
    public static final String KEY_AUTO_RESTART         = "auto_restart";
    // Start the stream again once the phone has started (BootReceiver)
    public static final String KEY_START_ON_BOOT        = "start_on_boot";
    public static final String KEY_AUTH_MODE            = "auth_mode";
    public static final String KEY_PIN                  = "pin";
    public static final String KEY_BASIC_USER           = "basic_user";
    public static final String KEY_BASIC_PASS           = "basic_pass";
    public static final String KEY_HTTPS_ENABLED        = "https_enabled";
    public static final String KEY_HTTPS_CERT_PASS      = "https_cert_pass";
    // The file the certificate is kept up to date from, if it follows one
    public static final String KEY_HTTPS_CERT_LINK      = "https_cert_link";
    public static final String KEY_HTTPS_CERT_LINK_NAME = "https_cert_link_name";
    public static final String KEY_KEEP_AWAKE           = "keep_awake";
    public static final String KEY_THEME                = "theme";
    public static final String KEY_MDNS                 = "mdns";
    // Networks viewers may come in through, as NetworkGate's keys, and whether from the internet too
    public static final String KEY_NETWORKS             = "networks";
    public static final String KEY_INTERNET_VIEWERS     = "internet_viewers";
    // RTSP for NVRs, on the web port, and ONVIF so they find the phone by themselves
    public static final String KEY_RTSP                 = "rtsp";
    public static final String KEY_ONVIF                = "onvif";
    // RTMP: pushed to a server while the stream runs; its address and stream key
    public static final String KEY_RTMP                 = "rtmp";
    public static final String KEY_RTMP_URL             = "rtmp_url";
    public static final String KEY_RTMP_KEY             = "rtmp_key";
    // WHIP: pushed to a WebRTC server while on, to its URL with its Bearer token
    public static final String KEY_WHIP                 = "whip";
    public static final String KEY_WHIP_URL             = "whip_url";
    public static final String KEY_WHIP_TOKEN           = "whip_token";
    public static final String KEY_BROWSERS             = "browsers";
    // Apps that open an address themselves (OctoPrint, VLC); unset, it follows Browsers
    public static final String KEY_DIRECT_LINKS         = "direct_links";
    // Motion detection told to NVRs, how small a movement counts (1 to 100), and seconds it stays on
    public static final String KEY_MOTION               = "motion";
    public static final String KEY_MOTION_SENSITIVITY   = "motion_sensitivity";
    public static final String KEY_MOTION_HOLD          = "motion_hold";
    // NVRs may use the flashlight, zoom, focus, the date stamp, and restart the stream
    public static final String KEY_NVR_CONTROL          = "nvr_control";
    public static final String KEY_FRONT_APP            = "front_app";
    /** The video and audio composers' chains, as {@link com.miroir.core.Composer} keeps them */
    public static final String KEY_VIDEO_MODS           = "video_mods";
    public static final String KEY_AUDIO_MODS           = "audio_mods";
    // Before the composers: each mod had a switch of its own, moved into the chains once
    /** The sound's source before the composers: apps, mic or both. Now KEY_SOUND_SOURCE, both a microphone step */
    private static final String OLD_SOUND_SOURCE = "sound_source";
    private static final String OLD_TIMESTAMP = "timestamp", OLD_GRAYSCALE = "grayscale", OLD_FLIP = "flip",
        OLD_EQ = "eq", OLD_EQ_BANDS = "eq_bands";
    /** What was cut off the screen's edges, "off" or "left,top,right,bottom": now a crop step first in the video chain */
    private static final String OLD_CROP = "crop";
    /** The camera page's place, size, second camera, its layout and a fixed turn: now bubbles and a turn step */
    private static final String OLD_CORNER = "camera_corner", OLD_SIZE = "camera_size", OLD_SECOND = "camera_second",
        OLD_LAYOUT = "camera_layout", OLD_TURN = "camera_turn";
    public static final String KEY_SOUND_ONLY           = "sound_only";
    public static final String KEY_AV_MODE              = "av_mode";
    /** The audio chain's source: phone or mic, see {@link SoundEnds} */
    public static final String KEY_SOUND_SOURCE         = "audio_source";
    // Made once: how NVRs know the phone again after a restart or a new address
    static final String KEY_DEVICE_ID                   = "device_id";
    public static final String KEY_VIDEO_CODEC          = "video_codec";
    public static final String KEY_AUDIO_CODEC          = "audio_codec";

    public static final String KEY_CONTROL              = "control";
    // Wireless debugging setup: its explanation was accepted, and it may be switched on by itself
    static final String KEY_WIRELESS_ACCEPTED = "wireless_accepted";
    static final String KEY_WIRELESS_AUTO     = "wireless_auto";

    public static final String KEY_MAX_WIDTH            = "max_width";
    public static final String KEY_MAX_HEIGHT           = "max_height";
    public static final String KEY_EXACT_SIZE           = "exact_size";
    public static final String KEY_SIZE_PX              = "size_px";
    public static final String KEY_SIZE_PERCENT         = "size_percent";

    private final SharedPreferences prefs;

    /**
     * The mods' old switches as chains, in the order they were drawn: flip and gray on the
     * picture, the date stamp over it; the equalizer on the sound. Once: the old keys go.
     */
    void moveModsIntoChains() {
        moveSwitchesIntoChains();
        moveBubbleIntoChain();
        moveCameraIntoChain();
        moveMicIntoChain();
        moveMicAloneIntoSource();
        moveCropIntoChain();
    }

    /**
     * The crop was a screen setting; now it's a crop step, first in the video chain, as it was cut
     * before the rest. The crop mod reads it: a build without one has nothing to move it into.
     */
    private void moveCropIntoChain() {
        String old = prefs.getString(OLD_CROP, null);
        if (old == null) return;
        com.miroir.core.Module m = com.miroir.core.Modules.find("crop");
        com.miroir.core.VideoStep c = m instanceof com.miroir.core.VideoMod ? ((com.miroir.core.VideoMod) m).step() : null;
        if (c != null && c.takes(old)) c.set(old);
        else c = null;
        try {
            org.json.JSONArray was = new org.json.JSONArray(prefs.getString(KEY_VIDEO_MODS, "[]")), now = new org.json.JSONArray();
            if (c != null && c.crop() != null) now.put(step("crop", c.value()));
            for (int i = 0; i < was.length(); i++) now.put(was.get(i));
            prefs.edit().putString(KEY_VIDEO_MODS, now.toString()).remove(OLD_CROP).apply();
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The sound's source from before the composers: the microphone alone is the source again;
     * both is a microphone step, first as it was mixed in before the rest.
     */
    private void moveMicIntoChain() {
        String source = prefs.getString(OLD_SOUND_SOURCE, null);
        if (source == null) return;
        try {
            org.json.JSONArray was = new org.json.JSONArray(prefs.getString(KEY_AUDIO_MODS, "[]")), now = new org.json.JSONArray();
            if ("both".equals(source)) now.put(step("mic", "100"));
            for (int i = 0; i < was.length(); i++) now.put(was.get(i));
            android.content.SharedPreferences.Editor e = prefs.edit().putString(KEY_AUDIO_MODS, now.toString()).remove(OLD_SOUND_SOURCE);
            if ("mic".equals(source)) e.putString(KEY_SOUND_SOURCE, SoundEnds.MIC);
            e.apply();
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Once, before the source was a setting: the microphone alone was a volume at 0 then a
     * microphone at 100, first in the chain, the source above them. That exact pair becomes the Microphone source; any
     * other chain stays as it is, with the phone's sound as the source.
     */
    private void moveMicAloneIntoSource() {
        if (prefs.contains(KEY_SOUND_SOURCE)) return;
        try {
            org.json.JSONArray was = new org.json.JSONArray(prefs.getString(KEY_AUDIO_MODS, "[]"));
            // With no source step the source is first: the pair silenced the phone's sound, then brought the microphone in
            boolean alone = was.length() >= 2 && is(was.optJSONObject(0), "volume", "0") && is(was.optJSONObject(1), "mic", "100")
                && !was.toString().contains("\"kind\":\"source\"");
            android.content.SharedPreferences.Editor e = prefs.edit().putString(KEY_SOUND_SOURCE, alone ? SoundEnds.MIC : SoundEnds.PHONE);
            if (alone) {
                org.json.JSONArray now = new org.json.JSONArray();
                for (int i = 2; i < was.length(); i++) now.put(was.get(i));
                e.putString(KEY_AUDIO_MODS, now.toString());
            }
            e.apply();
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A step that is exactly this kind, on, set to this value, and nothing more. */
    private static boolean is(org.json.JSONObject o, String kind, String value) {
        return o != null && o.length() == 3 && kind.equals(o.opt("kind")) && Boolean.TRUE.equals(o.opt("on")) && value.equals(o.opt("set"));
    }

    /**
     * The camera over the screen was a mode of the camera; now it's a bubble in the video chain.
     * First, as it was drawn under the mods, and the second camera's across from it.
     */
    private void moveBubbleIntoChain() {
        if (prefs.getInt(CameraSource.KEY_MODE, 0) != Compositor.OVER) return;
        try {
            String[] corners = {"tl", "tr", "bl", "br"}, sizes = {"small", "medium", "large"};
            int corner = prefs.getInt(OLD_CORNER, Compositor.BOTTOM_RIGHT), size = prefs.getInt(OLD_SIZE, Compositor.MEDIUM);
            corner = corner >= 0 && corner < 4 ? corner : Compositor.BOTTOM_RIGHT;
            size = size >= 0 && size < 3 ? size : Compositor.MEDIUM;
            org.json.JSONArray was = new org.json.JSONArray(prefs.getString(KEY_VIDEO_MODS, "[]")), now = new org.json.JSONArray();
            // Not again after a trip to an older build: a bubble already there stays the one
            java.util.Set<String> there = new java.util.HashSet<>();
            for (int i = 0; i < was.length(); i++) {
                org.json.JSONObject o = was.optJSONObject(i);
                if (o != null && "bubble".equals(o.optString("kind"))) there.add(o.optString("set"));
            }
            String main = corners[corner] + " " + sizes[size] + " main", second = corners[corner ^ 1] + " " + sizes[size] + " second";
            if (!there.contains(main)) now.put(step("bubble", main));
            // Across, on the same edge, as the two bubbles were
            if (prefs.getBoolean(OLD_SECOND, false) && !there.contains(second)) now.put(step("bubble", second));
            for (int i = 0; i < was.length(); i++) now.put(was.get(i));
            prefs.edit().putString(KEY_VIDEO_MODS, now.toString()).putInt(CameraSource.KEY_MODE, 0).apply();
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The camera alone had a second camera and a fixed turn of its own; now the second camera is a
     * bubble and the turn a step, first in the video chain. Bubbles over the screen keep the turn as
     * their own. Once: the old keys go, and a step already there isn't added again.
     */
    private void moveCameraIntoChain() {
        // The corner and size stay: an older build's camera over the screen is moved with them
        String[] old = {OLD_SECOND, OLD_LAYOUT, OLD_TURN};
        boolean any = false;
        for (String k : old) any |= prefs.contains(k);
        if (!any) return;
        try {
            boolean alone = prefs.getInt(CameraSource.KEY_MODE, 0) == Compositor.INSTEAD;
            int turn = prefs.getInt(OLD_TURN, -1);
            String fixed = turn == 0 || turn == 90 || turn == 180 || turn == 270 ? String.valueOf(turn) : null;
            String[] corners = {"tl", "tr", "bl", "br"}, sizes = {"small", "medium", "large"};
            int corner = prefs.getInt(OLD_CORNER, Compositor.BOTTOM_RIGHT), size = prefs.getInt(OLD_SIZE, Compositor.MEDIUM);
            corner = corner >= 0 && corner < 4 ? corner : Compositor.BOTTOM_RIGHT;
            size = size >= 0 && size < 3 ? size : Compositor.MEDIUM;
            org.json.JSONArray was = new org.json.JSONArray(prefs.getString(KEY_VIDEO_MODS, "[]")), now = new org.json.JSONArray();
            java.util.Set<String> there = new java.util.HashSet<>();
            for (int i = 0; i < was.length(); i++) {
                org.json.JSONObject o = was.optJSONObject(i);
                if (o != null) there.add(o.optString("kind") + " " + o.optString("set"));
            }
            // Turned, the main camera is the turn step's; the second's bubble turns as much on its own
            if (alone && fixed != null && turn != 0 && !there.contains("turn " + fixed)) now.put(step("turn", fixed));
            String second = corners[corner] + " " + sizes[size] + " second" + (alone && fixed != null && turn != 0 ? " " + fixed : "");
            if (alone && prefs.getBoolean(OLD_SECOND, false) && !there.contains("bubble " + second)) now.put(step("bubble", second));
            for (int i = 0; i < was.length(); i++) {
                org.json.JSONObject o = was.optJSONObject(i);
                if (!alone && fixed != null && o != null && "bubble".equals(o.optString("kind"))) {
                    String set = o.optString("set");
                    boolean turned = false;
                    for (String w : set.trim().split("\\s+")) turned |= w.matches("0|90|180|270|auto");
                    if (!turned) o.put("set", (set + " " + fixed).trim());
                }
                now.put(was.get(i));
            }
            android.content.SharedPreferences.Editor e = prefs.edit().putString(KEY_VIDEO_MODS, now.toString());
            for (String k : old) e.remove(k);
            e.apply();
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void moveSwitchesIntoChains() {
        if (prefs.contains(KEY_VIDEO_MODS) && prefs.contains(KEY_AUDIO_MODS)) return;
        try {
            org.json.JSONArray video = new org.json.JSONArray(), audio = new org.json.JSONArray();
            String flip = prefs.getString(OLD_FLIP, "none");
            if ("horizontal".equals(flip) || "vertical".equals(flip)) video.put(step("flip", flip));
            if (prefs.getBoolean(OLD_GRAYSCALE, false)) video.put(step("gray", ""));
            if (prefs.getBoolean(OLD_TIMESTAMP, false)) video.put(step("stamp", "bl"));
            String eq = prefs.getString(OLD_EQ, "off");
            if ("custom".equals(eq)) audio.put(step("eq", "custom " + prefs.getString(OLD_EQ_BANDS, "0,0,0,0,0")));
            else if (!"off".equals(eq)) audio.put(step("eq", eq));
            android.content.SharedPreferences.Editor e = prefs.edit();
            if (!prefs.contains(KEY_VIDEO_MODS)) e.putString(KEY_VIDEO_MODS, video.toString());
            if (!prefs.contains(KEY_AUDIO_MODS)) e.putString(KEY_AUDIO_MODS, audio.toString());
            e.remove(OLD_FLIP).remove(OLD_GRAYSCALE).remove(OLD_TIMESTAMP).remove(OLD_EQ).remove(OLD_EQ_BANDS).apply();
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static org.json.JSONObject step(String kind, String value) throws org.json.JSONException {
        return new org.json.JSONObject().put("kind", kind).put("on", true).put("set", value);
    }

    public Settings(Context ctx) {
        this.prefs = ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public int getInt(String key, int defValue) { return prefs.getInt(key, defValue); }
    public void putInt(String key, int value)    { prefs.edit().putInt(key, value).apply(); }

    public boolean getBoolean(String key, boolean defValue) { return prefs.getBoolean(key, defValue); }
    public void putBoolean(String key, boolean value)       { prefs.edit().putBoolean(key, value).apply(); }

    public String getString(String key, String defValue) { return prefs.getString(key, defValue); }

    /** A UUID made the first time it's asked for, then kept. */
    public synchronized String deviceId() {
        String id = prefs.getString(KEY_DEVICE_ID, null);
        if (id == null) {
            id = java.util.UUID.randomUUID().toString();
            prefs.edit().putString(KEY_DEVICE_ID, id).apply();
        }
        return id;
    }
    public void putString(String key, String value)       { prefs.edit().putString(key, value).apply(); }
}
