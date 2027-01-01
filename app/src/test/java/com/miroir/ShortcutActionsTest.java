package com.miroir;

import android.Manifest;
import android.content.Intent;
import android.content.res.XmlResourceParser;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What launcher shortcuts and adb can start, and that the README says so. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ShortcutActionsTest {

    private static ActivityController<MainActivity> launch(String action) {
        Intent i = new Intent(RuntimeEnvironment.getApplication(), MainActivity.class).setAction("com.miroir." + action);
        return Robolectric.buildActivity(MainActivity.class, i).create().start().resume();
    }

    private static ActivityController<MainActivity> launch(Intent i) {
        return Robolectric.buildActivity(MainActivity.class, i.setClass(RuntimeEnvironment.getApplication(), MainActivity.class))
            .create().start().resume();
    }

    /** The screen capture consent, not the notification permission asked on every launch. */
    private static boolean asksForCapture(MainActivity a) {
        boolean asked = false;
        for (org.robolectric.shadows.ShadowActivity.IntentForResult r; (r = Shadows.shadowOf(a).getNextStartedActivityForResult()) != null; ) {
            if (!"android.content.pm.action.REQUEST_PERMISSIONS".equals(r.intent.getAction())) asked = true;
        }
        return asked;
    }

    private static Settings settings() { return new Settings(RuntimeEnvironment.getApplication()); }

    /** "flip horizontal, stamp bl": a composer's steps that are on, as kept. */
    static String chain(String key) throws org.json.JSONException {
        org.json.JSONArray a = new org.json.JSONArray(settings().getString(key, "[]"));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            org.json.JSONObject o = a.getJSONObject(i);
            if (!o.optBoolean("on", true)) continue;
            if (b.length() > 0) b.append(", ");
            b.append(o.getString("kind"));
            if (!o.optString("set").isEmpty()) b.append(' ').append(o.getString("set"));
        }
        return b.toString();
    }

    @Test
    public void everyShortcutStartsSomething() throws Exception {
        List<String> found = new ArrayList<>();
        XmlResourceParser x = RuntimeEnvironment.getApplication().getResources().getXml(R.xml.shortcuts);
        for (int e = x.getEventType(); e != XmlPullParser.END_DOCUMENT; e = x.next()) {
            if (e == XmlPullParser.START_TAG && "intent".equals(x.getName())) {
                found.add(x.getAttributeValue("http://schemas.android.com/apk/res/android", "action"));
            }
        }
        assertFalse(found.isEmpty());
        for (String a : found) {
            assertTrue(a + " is a shortcut nothing answers", Arrays.asList(MainActivity.ACTIONS).contains(a.replace("com.miroir.", "")));
        }
    }

    private static String doc(String name) throws Exception {
        File f = new File("../" + name);
        if (!f.exists()) f = new File(name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void theAdbPageListsEveryActionAndSetting() throws Exception {
        String text = doc("ADB_Shortcuts.md");
        for (String a : MainActivity.ACTIONS) assertTrue("ADB_Shortcuts.md doesn't mention com.miroir." + a, text.contains(a));
        for (String k : MainActivity.SET_KEYS) assertTrue("ADB_Shortcuts.md doesn't list " + k, text.contains("`" + k + "`"));
        for (String k : MainActivity.PROTECTION_KEYS) assertTrue("ADB_Shortcuts.md doesn't list " + k, text.contains("`" + k + "`"));
        for (com.miroir.core.Setting s : MainActivity.declared(AppModules.create())) {
            // A push's are also push_ and its id: the page says so once
            if (s.key.startsWith("push_")) continue;
            assertTrue("ADB_Shortcuts.md doesn't list " + s.key, text.contains("`" + s.key + "`"));
        }
        assertTrue("the README points to it", doc("README.md").contains("ADB_Shortcuts.md"));
    }

    private static Intent set() { return new Intent("com.miroir.SET"); }

    private static Intent toApp(Intent i) { return i.setClass(RuntimeEnvironment.getApplication(), MainActivity.class); }

    @Test
    public void setChangesThePicture() {
        ActivityController<MainActivity> c = launch(set().putExtra("codec", "h264").putExtra("fps", 30)
            .putExtra("quality", "80").putExtra("percent", "75%"));
        Settings s = settings();
        assertEquals(MiroirService.CODEC_H264, s.getString(Settings.KEY_VIDEO_CODEC, ""));
        assertEquals(30, s.getInt(Settings.KEY_FPS, 0));
        assertEquals(80, s.getInt(Settings.KEY_QUALITY, 0));
        assertEquals(75, s.getInt(Settings.KEY_SIZE_PERCENT, 0));
        assertFalse(s.getBoolean(Settings.KEY_SIZE_PX, false));
        c.destroy();
        c = launch(set().putExtra("size", "1000x801").putExtra("exact", true));
        assertTrue(s.getBoolean(Settings.KEY_SIZE_PX, false));
        assertTrue(s.getBoolean(Settings.KEY_EXACT_SIZE, false));
        // Encoders only take even sizes
        assertEquals(1000, s.getInt(Settings.KEY_MAX_WIDTH, 0));
        assertEquals(800, s.getInt(Settings.KEY_MAX_HEIGHT, 0));
        c.destroy();
    }

    @Test
    public void aFrameEveryFewSecondsForEInk() {
        ActivityController<MainActivity> c = launch(set().putExtra("fps", "0.2"));
        Settings s = settings();
        assertEquals(5000, s.getInt(Settings.KEY_FRAME_MS, 0));
        TextView value = c.get().findViewById(R.id.value_fps);
        assertEquals("0.2 fps", value.getText().toString());
        c.destroy();
        // A whole rate again ends it
        c = launch(set().putExtra("fps", 15));
        assertEquals(0, s.getInt(Settings.KEY_FRAME_MS, -1));
        assertEquals(15, s.getInt(Settings.KEY_FPS, 0));
        c.destroy();
    }

    @Test
    public void theEInkPresetIsGraySlowAndMjpeg() throws Exception {
        settings().putString(Settings.KEY_VIDEO_CODEC, MiroirService.CODEC_H264);
        ActivityController<MainActivity> c = launch("PRESET_EINK");
        Settings s = settings();
        assertEquals(2000, s.getInt(Settings.KEY_FRAME_MS, 0));
        assertEquals("gray", chain(Settings.KEY_VIDEO_MODS));
        assertEquals(MiroirService.CODEC_MJPEG, s.getString(Settings.KEY_VIDEO_CODEC, ""));
        assertEquals(75, s.getInt(Settings.KEY_SIZE_PERCENT, 0));
        assertEquals(c.get().getString(R.string.preset_eink), ((TextView) c.get().findViewById(R.id.tv_live_preset)).getText().toString());
        c.destroy();
        // Another preset brings the colors and whole frame rates back
        c = launch("PRESET_DASHBOARD");
        assertEquals("", chain(Settings.KEY_VIDEO_MODS));
        assertEquals(0, s.getInt(Settings.KEY_FRAME_MS, -1));
        c.destroy();
    }

    @Test
    public void theMusicPresetIsSoundOnlyInOpus() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO);
        settings().putInt(Settings.KEY_FPS, 30);
        ActivityController<MainActivity> c = launch("PRESET_MUSIC");
        Settings s = settings();
        assertTrue(s.getBoolean(Settings.KEY_SOUND_ONLY, false));
        assertTrue(s.getBoolean(Settings.KEY_AUDIO_ENABLED, true));
        assertEquals(MiroirService.CODEC_OPUS, s.getString(Settings.KEY_AUDIO_CODEC, ""));
        // The picture settings wait for the picture to come back
        assertEquals(30, s.getInt(Settings.KEY_FPS, 0));
        assertEquals(c.get().getString(R.string.preset_music), ((TextView) c.get().findViewById(R.id.tv_live_preset)).getText().toString());
        c.destroy();
        c = launch("PRESET_GAMING");
        assertFalse(s.getBoolean(Settings.KEY_SOUND_ONLY, true));
        c.destroy();
    }

    @Test
    public void flipTakesItsThreeWays() throws Exception {
        ActivityController<MainActivity> c = launch(set().putExtra("flip", "Horizontal"));
        assertEquals("flip horizontal", chain(Settings.KEY_VIDEO_MODS));
        c.destroy();
        c = launch(set().putExtra("flip", "diagonal"));
        assertEquals("flip horizontal", chain(Settings.KEY_VIDEO_MODS));
        c.destroy();
        c = launch(set().putExtra("flip", "vertical").putExtra("timestamp", "true"));
        assertEquals("flip vertical, stamp bl", chain(Settings.KEY_VIDEO_MODS));
        c.destroy();
        c = launch(set().putExtra("flip", "none"));
        assertEquals("stamp bl", chain(Settings.KEY_VIDEO_MODS));
        c.destroy();
    }

    /** A whole chain over adb: any kind, any number of times, in its order. */
    @Test
    public void takesAWholeChain() throws Exception {
        String chain = "[{\"kind\":\"stamp\",\"set\":\"tl Door\"},{\"kind\":\"flip\"},{\"kind\":\"stamp\",\"set\":\"br\"}]";
        ActivityController<MainActivity> c = launch(set().putExtra("video_mods", chain));
        assertEquals("stamp tl Door, flip horizontal, stamp br", chain(Settings.KEY_VIDEO_MODS));
        android.widget.LinearLayout list = c.get().findViewById(R.id.list_video_mods);
        // And the source's row, first
        assertEquals(4, list.getChildCount());
        assertEquals(c.get().getString(R.string.source_screen), ((TextView) list.getChildAt(0).findViewById(R.id.tv_mod_step_name)).getText().toString());
        c.destroy();
        c = launch(set().putExtra("video_mods", "not a chain"));
        assertEquals("stamp tl Door, flip horizontal, stamp br", chain(Settings.KEY_VIDEO_MODS));
        c.destroy();
    }

    /** The source alone: the audio chain stays as it is; both is no source any more. */
    @Test
    public void soundSourceSetsTheSourceAlone() throws Exception {
        String chain = "[{\"kind\":\"eq\",\"on\":true,\"set\":\"voice\"}]";
        settings().putString(Settings.KEY_AUDIO_MODS, chain);
        ActivityController<MainActivity> c = launch(set().putExtra("sound_source", "mic"));
        assertEquals(SoundEnds.MIC, settings().getString(Settings.KEY_SOUND_SOURCE, ""));
        assertEquals(chain, settings().getString(Settings.KEY_AUDIO_MODS, ""));
        c.destroy();
        for (String refused : new String[]{"both", "room"}) {
            c = launch(set().putExtra("sound_source", refused));
            assertEquals(SoundEnds.MIC, settings().getString(Settings.KEY_SOUND_SOURCE, ""));
            c.destroy();
        }
        c = launch(set().putExtra("sound_source", "apps"));
        assertEquals(SoundEnds.PHONE, settings().getString(Settings.KEY_SOUND_SOURCE, ""));
        assertEquals(chain, settings().getString(Settings.KEY_AUDIO_MODS, ""));
        c.destroy();
        c = launch(set().putExtra("sound_source", "mic"));
        c.destroy();
        c = launch(set().putExtra("sound_source", "phone"));
        assertEquals(SoundEnds.PHONE, settings().getString(Settings.KEY_SOUND_SOURCE, ""));
        c.destroy();
    }

    /** None on both pages: the second None is refused, over adb as on the page. */
    @Test
    public void picturesAndSoundsNoneNotBoth() throws Exception {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO);
        ActivityController<MainActivity> c = launch(set().putExtra("sound_only", "true"));
        assertTrue(settings().getBoolean(Settings.KEY_SOUND_ONLY, false));
        c.destroy();
        c = launch(set().putExtra("audio", "false"));
        assertTrue("the sound stays with no picture", settings().getBoolean(Settings.KEY_AUDIO_ENABLED, true));
        c.get().findViewById(R.id.btn_source_sound_none).performClick();
        assertTrue(settings().getBoolean(Settings.KEY_AUDIO_ENABLED, true));
        // Screen again, then no sound
        c.get().findViewById(R.id.btn_source_screen).performClick();
        assertFalse(settings().getBoolean(Settings.KEY_SOUND_ONLY, true));
        c.get().findViewById(R.id.btn_source_sound_none).performClick();
        assertFalse(settings().getBoolean(Settings.KEY_AUDIO_ENABLED, true));
        android.widget.LinearLayout list = c.get().findViewById(R.id.list_audio_mods);
        assertEquals(c.get().getString(R.string.no_sound), ((TextView) list.getChildAt(0).findViewById(R.id.tv_mod_step_name)).getText().toString());
        c.get().findViewById(R.id.btn_source_none).performClick();
        assertFalse(settings().getBoolean(Settings.KEY_SOUND_ONLY, true));
        c.destroy();
        c = launch(set().putExtra("sound_only", "true"));
        assertFalse(settings().getBoolean(Settings.KEY_SOUND_ONLY, true));
        // A source brings the sound back, the last one picked
        c.get().findViewById(R.id.btn_source_phone).performClick();
        assertTrue(settings().getBoolean(Settings.KEY_AUDIO_ENABLED, false));
        c.destroy();
    }

    /** The source as a step: kept where it was put, and the three ways still found and set around it. */
    @Test
    public void theSourceMovesOverAdb() throws Exception {
        String chain = "[{\"kind\":\"stamp\",\"set\":\"bl\"},{\"kind\":\"source\"}]";
        ActivityController<MainActivity> c = launch(set().putExtra("video_mods", chain));
        assertEquals("stamp bl, source", chain(Settings.KEY_VIDEO_MODS));
        android.widget.LinearLayout list = c.get().findViewById(R.id.list_video_mods);
        assertEquals(c.get().getString(R.string.source_screen), ((TextView) list.getChildAt(1).findViewById(R.id.tv_mod_step_name)).getText().toString());
        c.destroy();
        // A crop from adb goes under the source, where it cuts the screen
        c = launch(set().putExtra("crop", "10,0,0,0"));
        assertEquals("stamp bl, source, crop 10,0,0,0", chain(Settings.KEY_VIDEO_MODS));
        c.destroy();
        // The audio chain's source moves the same way; sound_source never touches it
        c = launch(set().putExtra("audio_mods", "[{\"kind\":\"mic\"},{\"kind\":\"volume\",\"set\":\"0\"},{\"kind\":\"source\"}]"));
        c.destroy();
        c = launch(set().putExtra("sound_source", "mic"));
        assertEquals("mic 100, volume 0, source", chain(Settings.KEY_AUDIO_MODS));
        c.destroy();
    }

    static com.miroir.core.Composer<com.miroir.core.AudioStep> load(String key) {
        com.miroir.core.Composer<com.miroir.core.AudioStep> c = com.miroir.core.Composer.audio();
        c.load(settings().getString(key, "[]"));
        return c;
    }

    @Test
    public void eqTakesPresetsAndBands() throws Exception {
        ActivityController<MainActivity> c = launch(set().putExtra("eq", "voice").putExtra("eq_bands", "2,0,-1,3,1"));
        assertEquals("eq voice", chain(Settings.KEY_AUDIO_MODS));
        c.destroy();
        // Past ±12, or not five bands: refused
        c = launch(set().putExtra("eq", "loud").putExtra("eq_bands", "20,0,0,0,0"));
        assertEquals("eq voice", chain(Settings.KEY_AUDIO_MODS));
        c.destroy();
        c = launch(set().putExtra("eq", "off"));
        assertEquals("", chain(Settings.KEY_AUDIO_MODS));
        c.destroy();
        c = launch(set().putExtra("eq", "custom").putExtra("eq_bands", "-12,-12,-12,-12,-12"));
        assertEquals("eq custom -12,-12,-12,-12,-12", chain(Settings.KEY_AUDIO_MODS));
        c.destroy();
        // Bands alone: custom with them
        c = launch(set().putExtra("eq_bands", "1,2,3,4,5"));
        assertEquals("eq custom 1,2,3,4,5", chain(Settings.KEY_AUDIO_MODS));
        c.destroy();
    }

    @Test
    public void avModeTakesItsTwoWays() {
        ActivityController<MainActivity> c = launch(set().putExtra("av_mode", "sync"));
        assertEquals(MiroirService.AV_SYNC, settings().getString(Settings.KEY_AV_MODE, ""));
        c.destroy();
        c = launch(set().putExtra("av_mode", "fast"));
        assertEquals(MiroirService.AV_SYNC, settings().getString(Settings.KEY_AV_MODE, ""));
        c.destroy();
        c = launch(set().putExtra("av_mode", "low_delay"));
        assertEquals(MiroirService.AV_LOW_DELAY, settings().getString(Settings.KEY_AV_MODE, ""));
        c.destroy();
    }

    @Test
    public void wrongValuesAreRefusedAndTheRestIsSet() {
        ActivityController<MainActivity> c = launch(set().putExtra("fps", 500).putExtra("codec", "vp9")
            .putExtra("colour", "red").putExtra("quality", 60));
        Settings s = settings();
        assertEquals(60, s.getInt(Settings.KEY_QUALITY, 0));
        assertEquals(24, s.getInt(Settings.KEY_FPS, 24));
        String said = String.valueOf(org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertTrue(said, said.contains("fps=500") && said.contains("codec=vp9") && said.contains("colour=red"));
        c.destroy();
    }

    @Test
    public void protectionOnlyOnceTheAppAllowsIt() {
        Settings s = settings();
        s.putString(Settings.KEY_AUTH_MODE, MiroirService.AuthMode.PIN.name());
        s.putString(Settings.KEY_PIN, "111111");
        ActivityController<MainActivity> c = launch(set().putExtra("auth", "none").putExtra("pin", "222222")
            .putExtra("control", "anyone").putExtra("https", false).putExtra("fps", 15)
            .putExtra("rtmp_url", "rtmp://elsewhere/live").putExtra("rtmp_key", "k").putExtra("rtmp", true));
        assertEquals(MiroirService.AuthMode.PIN.name(), s.getString(Settings.KEY_AUTH_MODE, ""));
        // Nor where the screen is sent
        assertEquals("", s.getString(Settings.KEY_RTMP_URL, ""));
        assertFalse(s.getBoolean(Settings.KEY_RTMP, false));
        assertEquals("111111", s.getString(Settings.KEY_PIN, ""));
        assertEquals(com.miroir.core.RemoteControl.Rights.NONE.name(), s.getString(Settings.KEY_CONTROL, com.miroir.core.RemoteControl.Rights.NONE.name()));
        // What anyone may change still is
        assertEquals(15, s.getInt(Settings.KEY_FPS, 0));
        s.putBoolean(Settings.KEY_ADB_PROTECTION, true);
        c.newIntent(toApp(set().putExtra("auth", "password").putExtra("pin", "222222")
            .putExtra("user", "Sam").putExtra("password", "S3cret").putExtra("control", "ask")));
        assertEquals(MiroirService.AuthMode.BASIC.name(), s.getString(Settings.KEY_AUTH_MODE, ""));
        assertEquals("222222", s.getString(Settings.KEY_PIN, ""));
        assertEquals("Sam", s.getString(Settings.KEY_BASIC_USER, ""));
        assertEquals("S3cret", s.getString(Settings.KEY_BASIC_PASS, ""));
        assertEquals(com.miroir.core.RemoteControl.Rights.REQUEST.name(), s.getString(Settings.KEY_CONTROL, ""));
        c.destroy();
    }

    /** Every setting the app keeps can be changed over adb: a new one without a key fails here. */
    @Test
    public void everySettingHasAnAdbKey() throws Exception {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO);
        java.util.Set<String> kept = new java.util.TreeSet<>();
        for (Class<?> owner : new Class<?>[]{Settings.class, CameraSource.class})
            for (java.lang.reflect.Field f : owner.getDeclaredFields())
                if (f.getName().startsWith("KEY_") && f.getType() == String.class) {
                    f.setAccessible(true);
                    kept.add((String) f.get(null));
                }
        // Set by picking a file, by pairing, or a camera Robolectric doesn't have
        kept.removeAll(Arrays.asList(Settings.KEY_HTTPS_CERT_PASS, Settings.KEY_HTTPS_CERT_LINK, Settings.KEY_HTTPS_CERT_LINK_NAME,
            Settings.KEY_WIRELESS_ACCEPTED, Settings.KEY_WIRELESS_AUTO, CameraSource.KEY_MODE, CameraSource.KEY_BACK_LENS, CameraSource.KEY_FRONT_LENS,
            // Made by itself, never set
            Settings.KEY_DEVICE_ID));
        android.content.SharedPreferences prefs = RuntimeEnvironment.getApplication().getSharedPreferences("miroir_settings", 0);
        // The switch itself is only in the app, or any app could turn it on
        kept.remove(Settings.KEY_ADB_PROTECTION);
        new Settings(RuntimeEnvironment.getApplication()).putBoolean(Settings.KEY_ADB_PROTECTION, true);
        // Off first, so the sound's switch has a change to make: on, as the picture's None needs it
        new Settings(RuntimeEnvironment.getApplication()).putBoolean(Settings.KEY_AUDIO_ENABLED, false);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        java.util.Map<String, ?> before = new java.util.HashMap<>(prefs.getAll());
        c.newIntent(toApp(set()
            .putExtra("codec", "h264").putExtra("fps", "30").putExtra("quality", "55").putExtra("percent", "60")
            .putExtra("size", "1000x600").putExtra("exact", "true").putExtra("auto_quality", "true").putExtra("auto_locks", "size,fps").putExtra("fit_viewer", "true")
            .putExtra("audio", "true").putExtra("audio_codec", "opus").putExtra("sample_rate", "48000").putExtra("channels", "1")
            .putExtra("encoding", "float").putExtra("sound_source", "mic").putExtra("eq", "bass").putExtra("eq_bands", "1,2,-3,4,5").putExtra("port", "8099").putExtra("mdns", "false").putExtra("keep_awake", "false")
            .putExtra("auto_restart", "true").putExtra("camera", "off").putExtra("camera_lens", "front")
            .putExtra("camera_corner", "bottom_left").putExtra("camera_size", "large").putExtra("camera_turn", "90")
            .putExtra("auth", "password").putExtra("pin", "new").putExtra("user", "someone").putExtra("password", "new")
            .putExtra("https", "true").putExtra("control", "ask").putExtra("share_diagnostics", "true").putExtra("theme", "black")
            .putExtra("browsers", "false").putExtra("direct_links", "false").putExtra("rtsp", "true").putExtra("onvif", "true").putExtra("motion", "true").putExtra("motion_sensitivity", "80")
            .putExtra("motion_hold", "20").putExtra("nvr_control", "false").putExtra("timestamp", "true")
            .putExtra("crop", "0,4,0,6").putExtra("networks", "wifi,mobile").putExtra("internet", "true").putExtra("boot", "true").putExtra("h264_profile", "baseline")
            .putExtra("grayscale", "true").putExtra("flip", "vertical").putExtra("sound_only", "true")
            .putExtra("av_mode", "sync").putExtra("front_app", "true")
            .putExtra("rtmp", "true").putExtra("rtmp_url", "rtmp://example.com/live").putExtra("rtmp_key", "Key-1")
            .putExtra("whip", "true").putExtra("whip_url", "https://example.com/live/whip").putExtra("whip_token", "Secret")));
        java.util.Map<String, ?> after = prefs.getAll();
        java.util.Set<String> untouched = new java.util.TreeSet<>();
        for (String k : kept) if (java.util.Objects.equals(before.get(k), after.get(k))) untouched.add(k);
        assertTrue("no adb key changes " + untouched, untouched.isEmpty());
        c.destroy();
    }

    @Test
    public void startAsksForTheCapture() {
        ActivityController<MainActivity> c = launch("START_STREAM");
        assertTrue(asksForCapture(c.get()));
        c.destroy();
    }

    @Test
    public void autoQualityGoesOnAndOff() {
        ActivityController<MainActivity> c = launch("AUTO_QUALITY");
        assertTrue(settings().getBoolean(Settings.KEY_AUTO_QUALITY, false));
        c.destroy();
        c = launch(new Intent("com.miroir.AUTO_QUALITY").putExtra("on", false));
        assertFalse(settings().getBoolean(Settings.KEY_AUTO_QUALITY, true));
        c.destroy();
    }

    @Test
    public void controlCanOnlyBeTakenAway() {
        settings().putString(Settings.KEY_CONTROL, com.miroir.core.RemoteControl.Rights.UNLIMITED.name());
        ActivityController<MainActivity> c = launch("CONTROL_OFF");
        assertEquals(com.miroir.core.RemoteControl.Rights.NONE.name(), settings().getString(Settings.KEY_CONTROL, ""));
        c.destroy();
        for (String a : MainActivity.ACTIONS) assertFalse(a + " sounds like it turns control on", a.startsWith("CONTROL_") && !a.equals("CONTROL_OFF"));
    }

    @Test
    public void cameraNeedsACamera() {
        ActivityController<MainActivity> c = launch("CAMERA_INSTEAD");
        // No camera in Robolectric: says so, leaves the setting alone and doesn't start
        assertEquals(c.get().getString(R.string.no_camera), org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertEquals(0, settings().getInt(CameraSource.KEY_MODE, 0));
        assertFalse(asksForCapture(c.get()));
        c.destroy();
    }

    /** The corner and size are the first bubble's; the turn, a turn step of the whole picture. */
    @Test
    public void cameraPlacementFromAdb() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA);
        settings().putString(Settings.KEY_VIDEO_MODS, "[{\"kind\":\"bubble\",\"on\":true,\"set\":\"br medium main\"}]");
        ActivityController<MainActivity> c = launch(new Intent("com.miroir.CAMERA_OFF")
            .putExtra("lens", "front").putExtra("corner", "top_right").putExtra("size", "large").putExtra("turn", "270"));
        Settings s = settings();
        assertEquals(0, s.getInt(CameraSource.KEY_MODE, -1));
        assertTrue(s.getBoolean(CameraSource.KEY_FRONT, false));
        assertEquals("[{\"kind\":\"turn\",\"on\":true,\"set\":\"270\"},{\"kind\":\"bubble\",\"on\":false,\"set\":\"tr large main\"}]",
            s.getString(Settings.KEY_VIDEO_MODS, ""));
        c.destroy();
        c = launch(new Intent("com.miroir.SET").putExtra("camera_turn", "0"));
        assertFalse(settings().getString(Settings.KEY_VIDEO_MODS, "").contains("turn"));
        c.destroy();
    }

    @Test
    public void pauseWithoutAStreamDoesNothing() {
        ActivityController<MainActivity> c = launch("PAUSE_STREAM");
        assertEquals(null, Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        c.destroy();
    }

    @Test
    public void qrCodeStartsTheStreamFirst() {
        ActivityController<MainActivity> c = launch("SHOW_QR");
        assertTrue(asksForCapture(c.get()));
        c.destroy();
    }

    @Test
    public void otherAppsCantNameSomethingElse() {
        ActivityController<MainActivity> c = launch("SET_PIN");
        assertFalse(asksForCapture(c.get()));
        c.destroy();
    }
}
