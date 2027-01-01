package com.miroir;

import com.miroir.core.Preset;

import com.miroir.core.RemoteControl;
import com.miroir.core.ErrorReporter;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.media.AudioFormat;
import android.media.projection.MediaProjectionManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.SystemBarStyle;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.cardview.widget.CardView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.TextViewCompat;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends AppCompatActivity {

    private static final String TAG          = "Miroir";
    private boolean qrWhenUp;
    static final String ACTION_START_STREAM  = "com.miroir.START_STREAM";
    private static final int    DEFAULT_PORT = 8080;

    private static final SecureRandom secureRandom = new SecureRandom();

    private static final int[][] RESOLUTIONS = {{854, 480}, {1280, 720}, {1920, 1080}};
    /** The shares of the screen offered, in percent: Light, Balanced, Sharp. */
    private static final int[] PERCENTS = {50, 75, 100};
    /** Where a drag on each bar stops. Any value in between can be typed. */
    private static final int[] QUALITY_STOPS = {10, 20, 30, 40, 50, 60, 70, 80, 90, 100}, FPS_STOPS = {5, 10, 15, 24, 30, 60, 90, 120};
    static final int MIN_SIZE = MiroirService.MIN_SIZE, MAX_SIZE = MiroirService.MAX_SIZE, MAX_FPS = 120;


    private TextView tvStatus, tvUrl, tvUrlScheme, tvUrlLabel, tvUrlHint, tvPin, tvViewers;
    private TextView valueQuality, valueSize, valueFps, nowQuality, nowSize, nowFps, tvFpsHint;
    private ValueBar barQuality, barSize, barFps;
    private TextView tvSizeHint;
    private Button   btnUnitPercent, btnUnitPx, btnCodecMjpeg, btnCodecH264, btnCodecH265;
    // Auto, Baseline, Main, High, in com.miroir.core.VideoCodec.PROFILES's order
    private final Button[] btnProfiles = new Button[com.miroir.core.VideoCodec.PROFILES.length];
    private View     blockProfile;
    private TextView tvProfileHint;
    private String   h264Profile = com.miroir.core.VideoCodec.AUTO;
    private Button   btnToggle, btnPause;
    private com.google.android.material.button.MaterialButton btnLight;
    private Button   btnPinRegen, btnBasicRegen, btnShare;
    private int          selectedQuality = 70;
    private SwitchCompat switchAutoRestart;
    private SwitchCompat switchHttps;
    private View     layoutCert;
    private TextView tvCertStatus;
    private Button   btnCertImport, btnCertFollow, btnCertRemove;
    private SwitchCompat switchKeepAwake, switchAutoQuality, switchFitViewer;
    private View rowFitViewer;
    private boolean fitViewer;
    private TextView     tvAutoNow;
    /** Auto quality's locks: quality, size and frame rate. */
    private ImageButton  lockQuality, lockSize, lockFps;
    private int          autoLocks;
    private SwitchCompat switchMdns, switchShareDiagnostics, switchAdbProtection, switchInternet, switchBoot, switchFrontApp;
    private boolean frontApp;
    private TextView tvBootHint;
    private TextView tvNetworksSummary;
    private SwitchCompat switchBrowsers, switchDirectLinks, switchRtsp, switchOnvif, switchMotion, switchNvrControl, switchRtmp;
    private EditText editRtmpUrl, editRtmpKey;
    private TextView tvRtmpState;
    private boolean rtmpEnabled;
    private String rtmpUrl = "", rtmpKey = "";
    private TextView tvRtspAddress, tvDirectLinks, tvNvrDetails, tvMotionNow, valueMotionSensitivity, valueMotionHold;
    private View blockOnvif, blockMotion, blockNvrOnvif;
    private ValueBar barMotionSensitivity, barMotionHold;
    private static final int[] MOTION_SENSITIVITY_STOPS = {1, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100};
    private static final int[] MOTION_HOLD_STOPS = {2, 3, 5, 10, 15, 20, 30, 45, 60};
    /** Set while the service's own change is shown, so it isn't sent back. */
    private boolean showingServiceChange;
    /** Each preset's card, by its id: those the layout places, then any other added at the end */
    private final java.util.Map<String, View> presetCards = new java.util.LinkedHashMap<>();
    private RadioGroup groupAuth, groupControl;
    private View     btnIpDropdown;
    // The Sound page: the audio chain's source and codec
    private SoundPage soundPage;
    private TextView tvQualityLabel, tvVideoCodecHint;
    private ImageButton  btnTheme;
    private EditText editPort, editBasicUser, editBasicPass;
    // Sound without the picture
    private boolean soundOnly;
    // The composers: the picture's and the sound's mods, each a chain
    private ComposerPage<com.miroir.core.VideoStep> videoPage;
    private ComposerPage<com.miroir.core.AudioStep> audioPage;
    private View     layoutPinRow, layoutBasicRow, rowUrlActions;
    private ImageView ivQrInline;
    private AdaptiveLayout layout;
    private SwitchCompat switchControl;
    private View     controlSources, controlWireless, tvControlHttp;
    private TextView tvControlEither, tvAccessibilityStatus, tvWirelessStatus;
    private Button   btnAccessibility, btnWireless;
    private RemoteControl.Rights controlRights = RemoteControl.Rights.NONE;
    private View     blockReady, rowStatus, cardStream, cardHome, cardLivePreset, layoutPresets, blockPin;
    private TextView tvPinThen, tvPinBig, tvLivePreset, tvLivePresetSummary;
    private OnBackPressedCallback backToStart;
    /** Holds a test connection to wireless debugging while its row is on screen. */
    private final Object wirelessCheck = new Object();
    private boolean checkingWireless;
    private AlertDialog controlDialog;

    private Settings settings;

    // Theme setting values and their labels, in menu order
    // Material You ("you") is last so older Android versions can simply leave it off
    private static final String[] THEME_KEYS   = {"system", "light", "dark", "black", "contrast", "you"};
    /** The first themes on offer: Light keeps System, Light and Dark; wallpaper colors need Android 12. */
    private static int themeCount() {
        if (Light.ON) return 3;
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? THEME_KEYS.length : THEME_KEYS.length - 1;
    }
    private static final int[]    THEME_LABELS = {R.string.theme_system, R.string.theme_light, R.string.theme_dark,
        R.string.theme_black, R.string.theme_contrast, R.string.theme_you};

    private boolean isStreaming        = false;
    private boolean autoRestart        = false;
    private int     selectedFps        = 24;
    // Below one frame a second (e-ink): the time between frames, 0 when the rate is selectedFps
    private int     frameMs;
    private boolean audioEnabled       = true;
    private String  avMode             = MiroirService.AV_LOW_DELAY;
    private View    groupAv;
    private Button  btnAvSync, btnAvLowDelay;
    private boolean httpsEnabled       = false;
    private boolean keepAwake          = true;
    private boolean autoQuality;
    private boolean mdnsEnabled        = true;
    private Set<NetworkGate.Kind> networks = EnumSet.copyOf(NetworkGate.DEFAULT);
    private boolean internetViewers;
    private boolean browsersEnabled = true, directLinksEnabled = true, rtspEnabled, onvifEnabled, motionEnabled, nvrControlEnabled = true;
    private int motionSensitivity = 50, motionHold = 5;
    private boolean shareDiagnostics   = false;
    private String  videoCodec         = MiroirService.CODEC_MJPEG;
    private int     selectedPort       = DEFAULT_PORT;
    private int     maxWidthPref     = 1280;
    private int     maxHeightPref    = 720;
    private boolean exactSize        = false;
    /** The size is in pixels (maxWidthPref, maxHeightPref, exactSize) rather than a share of the screen. */
    private boolean sizePx           = false;
    private int     sizePercent      = 100;
    private String  currentUrl         = "";
    private String  currentHost        = "";
    private boolean isResumed          = false;
    private boolean pendingAutoRestart = false;

    private MiroirService.AuthMode authMode  = MiroirService.AuthMode.NONE;
    private String currentPin;
    private String basicUser;
    private String basicPass;

    private final BroadcastReceiver stoppedReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (MiroirService.ACTION_PAUSE_CHANGED.equals(intent.getAction())) {
                if (isStreaming) refreshPauseButton();
                return;
            }
            if (MiroirService.ACTION_LIGHT_CHANGED.equals(intent.getAction())) {
                refreshLightButton();
                return;
            }
            if (MiroirService.ACTION_CERT_CHANGED.equals(intent.getAction())) {
                refreshCertViews();
                return;
            }
            if (MiroirService.ACTION_ADDRESS_KEPT.equals(intent.getAction())) {
                if (isStreaming) showKeptAddress();
                return;
            }
            if (MiroirService.ACTION_VIEWERS_CHANGED.equals(intent.getAction())) {
                if (whipPage != null) whipPage.refresh();
                if (isStreaming) refreshViewers();
                return;
            }
            if (MiroirService.ACTION_MOTION.equals(intent.getAction())) {
                showMotion(intent.getBooleanExtra(MiroirService.EXTRA_MOTION_NOW, false),
                    intent.getFloatExtra(MiroirService.EXTRA_MOTION_LEVEL, 0), intent.getFloatExtra(MiroirService.EXTRA_MOTION_THRESHOLD, 0));
                return;
            }
            if (MiroirService.ACTION_CAMERA_SWAPPED.equals(intent.getAction())) {
                // A viewer's Swap is in the settings already; a failed second camera is said once
                if (cameraSource != null) cameraSource.refresh();
                if (intent.getBooleanExtra(MiroirService.EXTRA_SECOND_FAILED, false))
                    Toast.makeText(MainActivity.this, R.string.camera_second_failed, Toast.LENGTH_LONG).show();
                return;
            }
            if (MiroirService.ACTION_MODS_CHANGED.equals(intent.getAction())) {
                // An NVR's clock button or a viewer: the service has it, and kept it in the settings
                if (videoPage != null) videoPage.reload();
                refreshSummaries();
                return;
            }
            if (MiroirService.ACTION_CONTROL_CHANGED.equals(intent.getAction())) {
                // Stop control in the notification can change the setting
                controlRights = RemoteControl.Rights.parse(settings.getString(Settings.KEY_CONTROL, null));
                refreshControlViews();
                showControlRequest();
                return;
            }
            if (MiroirService.ACTION_STOPPED.equals(intent.getAction())) {
                isStreaming = false;
                updateStatusStopped();
                // Only when the system ended the stream, not on a user Stop
                if (autoRestart && !intent.getBooleanExtra(MiroirService.EXTRA_USER_STOP, false)) {
                    // The capture consent dialog can only be shown from the foreground
                    if (isResumed) requestCapturePermission();
                    else pendingAutoRestart = true;
                }
            }
        }
    };

    private final ActivityResultLauncher<Intent> projectionLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                startStreamingService(result.getResultCode(), result.getData());
            } else {
                Toast.makeText(this, R.string.capture_denied, Toast.LENGTH_SHORT).show();
            }
        });

    // Needed for playback capture too, not just the microphone
    private final ActivityResultLauncher<String[]> certPicker =
        registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (!Light.ON && uri != null) askCertPassword(uri, false);
        });

    private final ActivityResultLauncher<String[]> certFilePicker =
        registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (!Light.ON && uri != null) askCertPassword(uri, true);
        });

    private androidx.core.util.Consumer<Boolean> cameraAnswer;
    private final ActivityResultLauncher<String> cameraPermissionLauncher =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            androidx.core.util.Consumer<Boolean> then = cameraAnswer;
            cameraAnswer = null;
            if (then != null) then.accept(granted);
        });
    private CameraSource cameraSource;
    /** Null in builds without the whip module. */
    private WhipPage whipPage;
    /** Push targets with no page of their own, such as SRT from a plugin */
    private PushPage pushPage;
    private TvPage castPage;
    private DiagnosticsPage diagnosticsPage;

    private final ActivityResultLauncher<String> audioPermissionLauncher =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (!granted) {
                Toast.makeText(this, R.string.audio_denied, Toast.LENGTH_SHORT).show();
            }
            // The microphone alone has nothing else to ask for; refused, nothing is left to stream
            if (!isStreaming && micAlone()) { if (granted) startMicService(); }
            else if (!isStreaming) launchCapturePermission();
            else if (granted) applyToStream();
            else {
                // Nothing can be recorded: no sound, and so a picture again
                setSoundOnly(false);
                setAudio(false);
            }
        });

    /** The app's screen is in front: what only it shows (the live motion level) is worth sending. */
    static volatile boolean shown;

    private final ErrorReporter.ErrorListener errorListener = error -> {
        if (error.level == ErrorReporter.Level.ERROR || error.level == ErrorReporter.Level.FATAL) {
            runOnUiThread(() -> { if (!isDestroyed()) showErrorDialog(error); });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // The sources, codecs, mods and targets this build has
        com.miroir.core.Modules.install(AppModules.create(this));
        settings = new Settings(this);
        settings.moveModsIntoChains();
        prepareWindow(this, settings);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        // The targets' pages, drawn from what their modules declare
        TargetPage.drawAll(this);

        padForBars(this);

        fitLargeText();
        backToStart = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() { layout.back(); }
        };
        getOnBackPressedDispatcher().addCallback(this, backToStart);
        layout = new AdaptiveLayout(this, savedInstanceState, this::onPageChanged);
        if (AdaptiveLayout.isTv(this)) TvFocus.setUp(this);
        if (com.miroir.core.Modules.of(com.miroir.core.SoundSource.class).isEmpty()) findViewById(R.id.header_sound).setVisibility(View.GONE);
        bindViewsAndListeners();
        onPageChanged();
        Light.hideUnlisted(getWindow().getDecorView());

        // Only when missing: asking anyway opens Android's prompt screen on every start
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ActivityCompat.checkSelfPermission(this,
                android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        ErrorReporter.get().init(this);
        ErrorReporter.get().addListener(errorListener);

        // For the whole activity lifetime, so a stop while in the background still updates the UI
        IntentFilter serviceEvents = new IntentFilter(MiroirService.ACTION_STOPPED);
        serviceEvents.addAction(MiroirService.ACTION_PAUSE_CHANGED);
        serviceEvents.addAction(MiroirService.ACTION_LIGHT_CHANGED);
        serviceEvents.addAction(MiroirService.ACTION_VIEWERS_CHANGED);
        serviceEvents.addAction(MiroirService.ACTION_ADDRESS_KEPT);
        serviceEvents.addAction(MiroirService.ACTION_CERT_CHANGED);
        serviceEvents.addAction(MiroirService.ACTION_CONTROL_CHANGED);
        serviceEvents.addAction(MiroirService.ACTION_MOTION);
        serviceEvents.addAction(MiroirService.ACTION_MODS_CHANGED);
        serviceEvents.addAction(MiroirService.ACTION_CAMERA_SWAPPED);
        ContextCompat.registerReceiver(this, stoppedReceiver, serviceEvents, ContextCompat.RECEIVER_NOT_EXPORTED);

        if (MiroirService.isStreamActive()) {
            showActiveStream();
        } else {
            updateStatusStopped();
        }
        // Not on recreation: getIntent() would replay the shortcut and start a second capture
        if (savedInstanceState == null) handleShortcutIntent(getIntent());
    }

    /** Picks up a stream this screen didn't start. HTTPS can differ from what was saved, so take the service's value. */
    private void showActiveStream() {
        isStreaming  = true;
        httpsEnabled = MiroirService.isHttpsEnabled();
        switchHttps.setChecked(httpsEnabled);
        updateStatusRunning();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShortcutIntent(intent);
    }

    // What shortcuts and adb can start, as "com.miroir." + the name. Nothing here can weaken the
    // stream's protection (PIN, HTTPS, who may control): this activity is open to every app.
    // SET's PROTECTION_KEYS wait for a switch only the app has.
    static final String[] ACTIONS = {"SET", "START_STREAM", "STOP_STREAM", "PAUSE_STREAM", "RESUME_STREAM", "TOGGLE_PAUSE",
        "SHOW_QR", "CAMERA_INSTEAD", "CAMERA_OVER", "CAMERA_OFF", "AUTO_QUALITY", "CONTROL_OFF",
        "PRESET_PRESENTATION", "PRESET_GAMING", "PRESET_DASHBOARD", "PRESET_LOW_BANDWIDTH", "PRESET_EINK", "PRESET_MUSIC",
        "CAST", "CAST_STOP"};

    private void handleShortcutIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (action == null || !action.startsWith("com.miroir.")) return;
        // Light does only what is on its list, and ignores the rest
        if (!Light.action(this, action.substring("com.miroir.".length()))) return;

        // PRESET_ and a preset's id in capitals: whichever the presets module offers
        Preset asked = presetFor(action.substring("com.miroir.".length()));
        if (asked != null) {
            if (asked.soundOnly && !MiroirService.canRecordSound()) return;
            applyPreset(asked);
            startIfStopped();
            return;
        }

        switch (action.substring("com.miroir.".length())) {
            case "SET":
                set(intent.getExtras(), settings.getBoolean(Settings.KEY_ADB_PROTECTION, false));
                break;
            case "START_STREAM":
                startIfStopped();
                break;
            case "BOOT_START":
                if (!Light.ON) bootStart();
                break;
            case "STOP_STREAM":
                if (isStreaming) stopStreaming();
                break;
            case "PAUSE_STREAM":
                pause(true);
                break;
            case "RESUME_STREAM":
                pause(false);
                break;
            case "TOGGLE_PAUSE":
                pause(!MiroirService.isPaused());
                break;
            case "SHOW_QR":
                if (isStreaming && currentUrl != null && !currentUrl.isEmpty()) showQrCode();
                else { qrWhenUp = true; startIfStopped(); }
                break;
            case "CAMERA_INSTEAD":
                if (!Light.ON) cameraSource.fromIntent(Compositor.INSTEAD, intent, this::startIfStopped);
                break;
            case "CAMERA_OVER":
                if (!Light.ON) cameraSource.fromIntent(Compositor.OVER, intent, this::startIfStopped);
                break;
            case "CAMERA_OFF":
                if (!Light.ON) cameraSource.fromIntent(0, intent, null);
                break;
            case "AUTO_QUALITY":
                switchAutoQuality.setChecked(intent.getBooleanExtra("on", true));
                break;
            case "CONTROL_OFF":
                setControlRights(RemoteControl.Rights.NONE);
                break;
            case "CAST":
                // It sends the stream to another device, like letting a viewer in
                if (!settings.getBoolean(Settings.KEY_ADB_PROTECTION, false)) {
                    Toast.makeText(this, getString(R.string.adb_only, "CAST"), Toast.LENGTH_LONG).show();
                    break;
                }
                String tv = intent.getStringExtra("tv"), dlna = intent.getStringExtra("dlna");
                if (tv != null && !tv.isEmpty()) castTo("cast", tv, intent.getIntExtra("port", 8009), intent.getStringExtra("name"));
                if (dlna != null && dlna.startsWith("http://")) castTo("dlna", dlna, 0, intent.getStringExtra("name"));
                break;
            case "CAST_STOP":
                stopCast(null);
                break;
        }
    }

    /** A value as a refusal may say it: never a declared secret (the RTMP key, the WHIP token...). */
    private static String shown(String key, Object raw) {
        if (raw == null) return "";
        com.miroir.core.Setting d = declared(key);
        return d != null && d.kind == com.miroir.core.Setting.Kind.SECRET ? "\u2026" : String.valueOf(raw);
    }

    /** What com.miroir.SET takes, open to any app: nothing here turns protection down. */
    static final String[] SET_KEYS = {"codec", "fps", "quality", "percent", "size", "exact", "auto_quality", "auto_locks", "fit_viewer",
        "audio", "audio_codec", "sample_rate", "channels", "encoding", "port", "mdns", "keep_awake", "auto_restart", "boot", "theme",
        "motion", "motion_sensitivity", "motion_hold", "nvr_control", "timestamp",
        "crop", "grayscale", "flip", "sound_only", "sound_source", "eq", "eq_bands", "video_mods", "audio_mods", "av_mode", "h264_profile", "camera", "camera_lens", "camera_corner", "camera_size", "camera_turn",
        "camera_swap"};
    /** Only once the app's own switch allows it: any app can send SET. */
    static final String[] PROTECTION_KEYS = {"auth", "pin", "user", "password", "https", "control", "share_diagnostics",
        "networks", "internet", "front_app"};

    /** The settings the modules declare, with what adb calls each (see {@link com.miroir.core.Setting}). */
    static List<com.miroir.core.Setting> declared(List<com.miroir.core.Module> modules) {
        List<com.miroir.core.Setting> out = new ArrayList<>();
        for (com.miroir.core.Module m : modules) for (com.miroir.core.Setting s : m.settings()) if (s.stored()) out.add(s);
        return out;
    }

    /**
     * A row a target's declaration names; where that target isn't in the build, one off screen,
     * so the code around it runs the same.
     */
    private <T extends View> T drawn(int id, Class<T> type) {
        View v = findViewById(id);
        if (type.isInstance(v)) return type.cast(v);
        try {
            return type.getConstructor(android.content.Context.class).newInstance(this);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Puts any value adb sent, keeping its type. */
    @SuppressWarnings("deprecation")
    private static void putRaw(Bundle b, String key, Object v) {
        if (v instanceof Boolean) b.putBoolean(key, (Boolean) v);
        else if (v instanceof Integer) b.putInt(key, (Integer) v);
        else if (v instanceof Long) b.putLong(key, (Long) v);
        else if (v instanceof Float) b.putFloat(key, (Float) v);
        else if (v instanceof Double) b.putDouble(key, (Double) v);
        else if (v instanceof String[]) b.putStringArray(key, (String[]) v);
        else b.putString(key, v == null ? null : String.valueOf(v));
    }

    /** The declared setting adb's {@code name} is, or null. */
    static com.miroir.core.Setting declared(String name) {
        for (com.miroir.core.Setting s : declared(com.miroir.core.Modules.all())) if (s.named(name)) return s;
        return null;
    }

    /** Only once the app's own switch allows it. */
    static boolean guarded(String key) {
        if (Arrays.asList(PROTECTION_KEYS).contains(key)) return true;
        com.miroir.core.Setting s = declared(key);
        return s != null && s.guarded;
    }

    /**
     * Changes settings the way their controls do: checked, saved, shown and sent to a running
     * stream. Says what it couldn't take, and goes on with the rest.
     */
    @SuppressWarnings("deprecation")
    private void set(Bundle given, boolean protectionAllowed) {
        if (given == null) return;
        // Other names a module declares for its settings become the names they're kept under
        Bundle extras = new Bundle();
        for (String k : given.keySet()) {
            com.miroir.core.Setting d = declared(k);
            String to = d != null ? d.key : k;
            if (!to.equals(k) && given.containsKey(to)) continue;
            putRaw(extras, to, given.get(k));
        }
        List<String> refused = new ArrayList<>();
        String theme = null;
        Intent camera = new Intent();
        int cameraMode = -1;
        boolean cameraChanged = false;
        // Browsers and Direct links last: RTSP or ONVIF turned on in the same command lets them go off
        List<String> keys = new ArrayList<>(new java.util.TreeSet<>(extras.keySet()));
        for (String last : new String[]{"direct_links", "browsers"}) if (keys.remove(last)) keys.add(last);
        for (String key : keys) {
            Object raw = extras.get(key);
            String v = raw == null ? "" : String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
            // Light takes only the settings on its list, as if the others didn't exist
            if (!Light.key(this, key)) {
                refused.add(key + "=" + shown(key, raw));
                continue;
            }
            // A push sends the stream out: as protected as RTMP's settings
            if ((guarded(key) || PushPage.handles(key)) && !protectionAllowed) {
                Toast.makeText(this, getString(R.string.adb_only, key), Toast.LENGTH_LONG).show();
                ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, key + " not changed: protection settings are locked in the app");
                continue;
            }
            boolean ok = true;
            if (PushPage.handles(key)) {
                // The switch after the address and key, which may come in the same command
                if (pushPage != null && !key.endsWith("_url") && !key.endsWith("_key")) {
                    for (String k : new String[]{key + "_url", key + "_key"}) {
                        if (extras.containsKey(k)) pushPage.set(k, String.valueOf(extras.get(k)));
                    }
                }
                if (pushPage == null || !pushPage.set(key, raw == null ? null : String.valueOf(raw))) refused.add(key + "=" + shown(key, raw));
                continue;
            }
            switch (key) {
                case "codec": {
                    ok = (v.equals(MiroirService.CODEC_MJPEG) && MiroirService.jpegCodec() != null)
                        || (v.equals(MiroirService.CODEC_H264) && MiroirService.codec(MiroirService.CODEC_H264) != null)
                        || (v.equals(MiroirService.CODEC_H265) && MiroirService.codec(MiroirService.CODEC_H265) != null);
                    if (ok && !v.equals(videoCodec)) codecButton(v).performClick();
                    break;
                }
                case "h264_profile": {
                    com.miroir.core.VideoCodec vc = MiroirService.codec(MiroirService.CODEC_H264);
                    String p = vc != null ? vc.parseProfile(v) : null;
                    ok = p != null && vc.offers(p);
                    if (ok) setH264Profile(p);
                    break;
                }
                case "fps": {
                    int centi = FrameRate.parse(v);
                    ok = centi > 0;
                    if (ok) setFrameRate(centi);
                    break;
                }
                case "quality": {
                    int n = parseInt(v);
                    ok = n >= 10 && n <= 100;
                    if (ok) setQuality(n);
                    break;
                }
                case "percent": {
                    int n = parseInt(v.replace("%", ""));
                    ok = n >= 10 && n <= 100;
                    if (ok) { setPercent(n); setUnit(false); }
                    break;
                }
                case "size": {
                    String[] wh = v.split("x");
                    int w = wh.length == 2 ? parseInt(wh[0]) : -1, h = wh.length == 2 ? parseInt(wh[1]) : -1;
                    ok = w >= MIN_SIZE && w <= MAX_SIZE && h >= MIN_SIZE && h <= MAX_SIZE;
                    if (ok) { setSize(w, h, parseBool(String.valueOf(extras.get("exact"))) == Boolean.TRUE); setUnit(true); }
                    break;
                }
                case "exact": {
                    Boolean b = parseBool(v);
                    ok = b != null;
                    // With size, it's taken there; alone, it changes how the size already set is used
                    if (ok && !extras.containsKey("size")) setSize(maxWidthPref, maxHeightPref, b);
                    break;
                }
                case "auto_quality": {
                    Boolean b = parseBool(v);
                    ok = b != null;
                    if (ok) switchAutoQuality.setChecked(b);
                    break;
                }
                case "fit_viewer": {
                    Boolean b = parseBool(v);
                    ok = b != null;
                    if (ok) switchFitViewer.setChecked(b);
                    break;
                }
                case "auto_locks": {
                    int locks = 0;
                    if (!v.equals("none")) for (String part : v.split(",")) {
                        switch (part.trim()) {
                            case "quality": locks |= AutoQuality.QUALITY; break;
                            case "size":    locks |= AutoQuality.SIZE; break;
                            case "fps":     locks |= AutoQuality.FPS; break;
                            default:        ok = false;
                        }
                    }
                    if (ok) {
                        autoLocks = locks;
                        settings.putInt(Settings.KEY_AUTO_LOCKS, autoLocks);
                        refreshLocks();
                        applyToStream();
                    }
                    break;
                }
                case "audio": {
                    Boolean b = parseBool(v);
                    // Off is the sound's None: refused while the picture is None too
                    ok = b != null && setAudio(b);
                    break;
                }
                case "audio_codec": {
                    ok = Arrays.asList(SoundEnds.CODECS).contains(v);
                    if (ok) soundPage.setCodec(v);
                    break;
                }
                case "sample_rate": {
                    ok = soundPage.setRate(parseInt(v));
                    break;
                }
                case "channels": {
                    ok = soundPage.setChannels(parseInt(v));
                    break;
                }
                case "encoding": {
                    int i = Arrays.asList("16bit", "8bit", "float").indexOf(v);
                    ok = i >= 0 && soundPage.setEncoding(new int[]{AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_PCM_8BIT, AudioFormat.ENCODING_PCM_FLOAT}[i]);
                    break;
                }
                case "port": {
                    int n = parseInt(v);
                    ok = n >= 1 && n <= 65535;
                    if (ok) { editPort.setText(String.valueOf(n)); validateAndApplyPort(); }
                    break;
                }
                case "rtmp_url": case "rtmp_key": {
                    // As typed: stream keys tell capitals apart
                    String typed = raw == null ? "" : String.valueOf(raw).trim();
                    (key.equals("rtmp_url") ? editRtmpUrl : editRtmpKey).setText(typed);
                    saveRtmpFields();
                    break;
                }
                case "rtmp": {
                    Boolean b = parseBool(v);
                    // After the address, which may come in the same command
                    if (b != null && extras.containsKey("rtmp_url")) {
                        editRtmpUrl.setText(String.valueOf(extras.get("rtmp_url")).trim());
                        if (extras.containsKey("rtmp_key")) editRtmpKey.setText(String.valueOf(extras.get("rtmp_key")).trim());
                        saveRtmpFields();
                    }
                    ok = b != null && (!b || rtmpAddressOk());
                    if (ok) switchRtmp.setChecked(b);
                    break;
                }
                case "browsers": case "direct_links": case "rtsp": case "onvif": case "motion": case "nvr_control": {
                    Boolean b = parseBool(v);
                    ok = b != null;
                    if (ok) (key.equals("browsers") ? switchBrowsers : key.equals("direct_links") ? switchDirectLinks : key.equals("rtsp") ? switchRtsp : key.equals("onvif") ? switchOnvif : key.equals("motion") ? switchMotion
                        : switchNvrControl).setChecked(b);
                    break;
                }
                // One mod as one switch over its composer's chain, as before the composers
                case "timestamp": case "grayscale": {
                    Boolean b = parseBool(v);
                    ok = b != null && turnMod(videoPage, key.equals("timestamp") ? "stamp" : "gray", b, null);
                    break;
                }
                case "flip": {
                    String f = MiroirService.parseFlip(v);
                    ok = f != null && turnMod(videoPage, "flip", !MiroirService.FLIP_NONE.equals(f), MiroirService.FLIP_NONE.equals(f) ? null : f);
                    break;
                }
                case "eq": {
                    String bands = extras.getString("eq_bands");
                    int[] d = parseEqBands("custom".equals(v) && bands == null ? "0,0,0,0,0" : bands);
                    ok = "off".equals(v) || java.util.Arrays.asList(EQ_PRESETS).contains(v) && (!"custom".equals(v) || d != null);
                    ok = ok && turnMod(audioPage, "eq", !"off".equals(v), "off".equals(v) ? null : "custom".equals(v) ? "custom " + joinBands(d) : v);
                    break;
                }
                case "eq_bands": {
                    int[] d = parseEqBands(v);
                    // With "eq", that key has them already
                    ok = d != null && (extras.containsKey("eq") || turnMod(audioPage, "eq", true, "custom " + joinBands(d)));
                    break;
                }
                case "video_mods": case "audio_mods": {
                    ComposerPage<?> page = key.equals("video_mods") ? videoPage : audioPage;
                    try {
                        new org.json.JSONArray(String.valueOf(raw));
                        ok = page != null && page.has();
                    } catch (org.json.JSONException e) {
                        ok = false;
                    }
                    if (ok) {
                        // As sent: a stamp's words keep their capitals
                        settings.putString(key.equals("video_mods") ? Settings.KEY_VIDEO_MODS : Settings.KEY_AUDIO_MODS, String.valueOf(raw));
                        page.reload();
                        page.changedOutside();
                    }
                    break;
                }
                case "crop": {
                    Crop c = Crop.parse(v);
                    ok = c != null && turnCrop(c);
                    break;
                }
                case "av_mode": {
                    ok = MiroirService.AV_SYNC.equals(v) || MiroirService.AV_LOW_DELAY.equals(v);
                    if (ok) setAvMode(v);
                    break;
                }
                case "sound_only": {
                    Boolean b = parseBool(v);
                    // Android records the phone's sound from 10 on
                    // Off from None is the screen again, not the camera
                    if (b != null && !b && soundOnly) settings.putInt(CameraSource.KEY_MODE, 0);
                    ok = b != null && (!b || MiroirService.canRecordSound()) && setSoundOnly(b);
                    break;
                }
                case "sound_source": {
                    // The source alone: the audio chain stays as it is
                    String source = SoundEnds.parseSource(v);
                    ok = source != null && MiroirService.hasMic();
                    if (ok) soundPage.setSource(source);
                    break;
                }
                case "motion_sensitivity": {
                    int n = parseInt(v);
                    ok = n >= 1 && n <= 100;
                    if (ok) setMotionSensitivity(n);
                    break;
                }
                case "motion_hold": {
                    int n = parseInt(v);
                    ok = n >= 1 && n <= 600;
                    if (ok) setMotionHold(n);
                    break;
                }
                case "mdns": case "keep_awake": case "auto_restart": case "https": case "share_diagnostics": case "front_app": {
                    Boolean b = parseBool(v);
                    ok = b != null;
                    if (ok) (key.equals("mdns") ? switchMdns : key.equals("keep_awake") ? switchKeepAwake
                        : key.equals("auto_restart") ? switchAutoRestart : key.equals("https") ? switchHttps
                        : key.equals("front_app") ? switchFrontApp : switchShareDiagnostics).setChecked(b);
                    break;
                }
                case "boot": {
                    Boolean b = parseBool(v);
                    ok = b != null;
                    if (ok) setStartOnBoot(b, false);
                    break;
                }
                case "theme": {
                    ok = Arrays.asList(THEME_KEYS).subList(0, themeCount()).contains(v);
                    if (ok) theme = v;
                    break;
                }
                case "camera": {
                    cameraMode = Arrays.asList("off", "instead", "over").indexOf(v);
                    ok = cameraMode >= 0;
                    if (ok) cameraMode = new int[]{0, Compositor.INSTEAD, Compositor.OVER}[cameraMode];
                    break;
                }
                case "camera_lens": case "camera_corner": case "camera_size": case "camera_turn": {
                    // The turn is a turn step of the whole picture now
                    ok = !key.equals("camera_turn") || Arrays.asList("auto", "0", "90", "180", "270").contains(v);
                    if (ok) { camera.putExtra(key.substring("camera_".length()), v); cameraChanged = true; }
                    break;
                }
                case "camera_swap": {
                    Boolean b = parseBool(v);
                    ok = b != null;
                    if (ok) { camera.putExtra("swap", String.valueOf(b)); cameraChanged = true; }
                    break;
                }
                case "auth": {
                    int i = Arrays.asList("none", "pin", "password").indexOf(v);
                    ok = i >= 0;
                    if (ok) setAuthMode(indexToAuthMode(i));
                    break;
                }
                case "pin": {
                    ok = v.equals("new") || v.matches("\\d{6}");
                    if (ok) {
                        currentPin = v.equals("new") ? generatePin() : v;
                        settings.putString(Settings.KEY_PIN, currentPin);
                        refreshAuthViews();
                        applyToStream();
                    }
                    break;
                }
                case "user": case "password": {
                    // As typed: a name or a password keeps its capitals
                    String typed = raw == null ? "" : String.valueOf(raw);
                    ok = !typed.isEmpty() && !typed.contains(":");
                    if (!ok) break;
                    if (key.equals("user")) {
                        basicUser = typed;
                        settings.putString(Settings.KEY_BASIC_USER, basicUser);
                        refreshNvrDetails();
                    } else {
                        basicPass = typed.equals("new") ? generatePassword() : typed;
                        settings.putString(Settings.KEY_BASIC_PASS, basicPass);
                    }
                    refreshAuthViews();
                    applyToStream();
                    break;
                }
                case "networks": {
                    Set<NetworkGate.Kind> chosen = NetworkGate.parse(v);
                    ok = chosen != null && !chosen.isEmpty();
                    if (ok) setNetworks(chosen);
                    break;
                }
                case "internet": {
                    Boolean b = parseBool(v);
                    ok = b != null;
                    if (ok) setInternetViewers(b);
                    break;
                }
                case "whip": case "whip_url": case "whip_token":
                    // The switch after the URL and token, which may come in the same command
                    if (key.equals("whip") && whipPage != null) {
                        for (String k : new String[]{"whip_url", "whip_token"}) {
                            if (extras.containsKey(k) && (protectionAllowed || !guarded(k))) {
                                whipPage.set(k, String.valueOf(extras.get(k)));
                            }
                        }
                    }
                    ok = whipPage != null && whipPage.set(key, raw == null ? null : String.valueOf(raw));
                    break;
                case "control": {
                    int i = Arrays.asList("off", "ask", "anyone").indexOf(v);
                    ok = i == 0 || (i > 0 && getResources().getBoolean(R.bool.control_supported));
                    if (ok) setControlRights(RemoteControl.Rights.values()[i]);
                    break;
                }
                default:
                    ok = false;
            }
            if (!ok) refused.add(key + "=" + shown(key, raw));
        }
        if (!Light.ON && (cameraChanged || cameraMode >= 0)) cameraSource.fromIntent(cameraMode >= 0 ? cameraMode : cameraSource.mode(), camera, null);
        if (!refused.isEmpty()) {
            String what = android.text.TextUtils.join(", ", refused);
            Toast.makeText(this, getString(R.string.adb_refused, what), Toast.LENGTH_LONG).show();
            ErrorReporter.get().warn(ErrorReporter.Source.SYSTEM, "Not set over adb: " + what);
        }
        refreshSummaries();
        // Last, as it starts this screen again
        if (theme != null && !theme.equals(settings.getString(Settings.KEY_THEME, "system"))) {
            settings.putString(Settings.KEY_THEME, theme);
            recreate();
        }
    }

    private static int parseInt(String v) {
        try { return Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return -1; }
    }

    private static Boolean parseBool(String v) {
        switch (v.trim().toLowerCase(Locale.ROOT)) {
            case "true": case "on": case "1": case "yes":  return Boolean.TRUE;
            case "false": case "off": case "0": case "no": return Boolean.FALSE;
            default: return null;
        }
    }

    /** Plays the stream on a Cast or DLNA TV, starting it first if needed. */
    void castTo(String kind, String host, int port, String name) {
        Intent svc = new Intent(this, MiroirService.class).setAction(MiroirService.ACTION_CAST)
            .putExtra(MiroirService.EXTRA_CAST_HOST, host).putExtra(MiroirService.EXTRA_CAST_PORT, port)
            .putExtra(MiroirService.EXTRA_CAST_NAME, name).putExtra(MiroirService.EXTRA_CAST_KIND, kind);
        startService(svc);
        startIfStopped();
    }

    /** Stops casting to one TV, or to all of them with null. */
    void stopCast(String host) {
        if (!isStreaming) return;
        startService(new Intent(this, MiroirService.class).setAction(MiroirService.ACTION_CAST_STOP)
            .putExtra(MiroirService.EXTRA_CAST_HOST, host));
    }

    private void startIfStopped() {
        if (!isStreaming) requestCapturePermission();
    }

    private void pause(boolean on) {
        if (!isStreaming) {
            Toast.makeText(this, R.string.not_streaming, Toast.LENGTH_SHORT).show();
            return;
        }
        if (on == MiroirService.isPaused()) return;
        startService(new Intent(this, MiroirService.class).setAction(on ? MiroirService.ACTION_PAUSE : MiroirService.ACTION_RESUME));
    }

    private void applyPreset(Preset preset) {
        // Sound first: the picture's None needs it
        if (preset.soundOnly || preset.audio) setAudio(true);
        setSoundOnly(preset.soundOnly);
        if (preset.soundOnly) {
            // Only the sound: the picture settings stay as they were, for when it comes back
            switchKeepAwake.setChecked(preset.keepAwake);
            SoundEnds ends = soundPage.ends();
            ends.codec(MiroirService.CODEC_OPUS);
            ends.rate(preset.sampleRate);
            ends.channels(2);
            soundPage.refresh();
            refreshCodecViews();
            applyToStream();
            refreshSummaries();
            return;
        }
        if (preset.frameMs > 0) setFrameRate(FrameRate.centi(preset.frameMs)); else setFps(preset.fps);
        setQuality(preset.quality);
        // Not in Light, which has no compositor to draw gray with
        if (!Light.ON) turnMod(videoPage, "gray", preset.gray, null);
        if (preset.frameMs > 0 && !MiroirService.CODEC_MJPEG.equals(videoCodec)) btnCodecMjpeg.performClick();
        setAudio(preset.audio);
        switchKeepAwake.setChecked(preset.keepAwake);

        sizePx             = false;
        sizePercent        = preset.percent;
        settings.putBoolean(Settings.KEY_SIZE_PX, false);
        settings.putInt(Settings.KEY_SIZE_PERCENT, sizePercent);
        SoundEnds ends = soundPage.ends();
        ends.rate(preset.sampleRate);
        ends.channels(2);
        ends.encoding(AudioFormat.ENCODING_PCM_16BIT);
        soundPage.refresh();
        refreshSizeViews();
        applyToStream();
        refreshPictureViews();
        refreshSummaries();
    }

    /** The preset the settings now match, or null when they're someone's own. */
    private Preset currentPreset() {
        for (Preset p : presets()) {
            if (p.soundOnly != soundOnly) continue;
            if (p.soundOnly) {
                if (audioEnabled && MiroirService.CODEC_OPUS.equals(soundPage.ends().codec())) return p;
                continue;
            }
            boolean rate = p.frameMs > 0 ? frameMs == p.frameMs && MiroirService.CODEC_MJPEG.equals(videoCodec)
                : frameMs == 0 && p.fps == selectedFps;
            if (rate && p.quality == selectedQuality && p.audio == audioEnabled && p.gray == grayOn()
                && !sizePx && p.percent == sizePercent) return p;
        }
        return null;
    }

    /** The presets the build offers, in order. */
    private static java.util.List<Preset> presets() {
        com.miroir.core.Presets m = com.miroir.core.Modules.first(com.miroir.core.Presets.class);
        return m != null ? m.presets() : java.util.Collections.emptyList();
    }

    /** The preset an adb action names ("PRESET_GAMING"), or null. */
    private static Preset presetFor(String action) {
        if (!action.startsWith("PRESET_")) return null;
        for (Preset p : presets()) if (action.equals("PRESET_" + p.id.toUpperCase(Locale.ROOT))) return p;
        return null;
    }

    /** Such as "75%, 15 fps, muted". */
    private String spec(String size, int fps, boolean audio) {
        return spec(size, getString(R.string.fps_value, fps), audio);
    }

    private String spec(String size, String fps, boolean audio) {
        String s = getString(R.string.summary_pair, size, fps);
        return audio ? s : getString(R.string.summary_pair, s, getString(R.string.muted));
    }

    /** A preset's card: the layout's own spot for it, or a new one at the end. */
    @android.annotation.SuppressLint("DiscouragedApi")
    private View presetCard(Preset p) {
        View card = presetCards.get(p.id);
        if (card != null) return card;
        int id = getResources().getIdentifier("btn_preset_" + p.id, "id", getPackageName());
        card = id != 0 ? findViewById(id) : null;
        if (card == null) {
            ViewGroup list = findViewById(R.id.layout_presets);
            card = getLayoutInflater().inflate(R.layout.item_preset, list, false);
            ViewGroup.MarginLayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Math.round(10 * getResources().getDisplayMetrics().density);
            list.addView(card, lp);
        }
        presetCards.put(p.id, card);
        return card;
    }

    private void setupPresets() {
        for (Preset p : presets()) {
            View card = presetCard(p);
            ((TextView) card.findViewById(R.id.preset_name)).setText(com.miroir.core.Words.get(this, p.name));
            ((TextView) card.findViewById(R.id.preset_hint)).setText(com.miroir.core.Words.get(this, p.hint));
            String fps = p.frameMs > 0 ? getString(R.string.fps_decimal, FrameRate.text(FrameRate.centi(p.frameMs), Locale.getDefault()))
                : getString(R.string.fps_value, p.fps);
            String spec = spec(getString(R.string.percent, p.percent), fps, p.audio);
            if (p.gray) spec = getString(R.string.summary_pair, spec, getString(R.string.gray_summary));
            if (p.spec != null) spec = com.miroir.core.Words.get(this, p.spec);
            ((TextView) card.findViewById(R.id.preset_spec)).setText(spec);
            card.setOnClickListener(v -> applyPreset(p));
        }
    }

    /** The start page: what's being shared, who can watch and who controls. */
    private void refreshHome() {
        if (layout == null || presetCards.isEmpty()) return;
        boolean tablet = layout.tablet();
        Preset now = currentPreset();
        for (Preset p : presets()) {
            View card = presetCard(p);
            card.setSelected(p == now);
            card.findViewById(R.id.preset_check).setVisibility(p == now ? View.VISIBLE : View.INVISIBLE);
        }
        blockReady.setVisibility(isStreaming ? View.GONE : View.VISIBLE);
        rowStatus.setVisibility(isStreaming ? View.VISIBLE : View.GONE);
        cardStream.setVisibility(isStreaming ? View.VISIBLE : View.GONE);
        layoutPresets.setVisibility(!isStreaming || tablet ? View.VISIBLE : View.GONE);
        cardLivePreset.setVisibility(isStreaming && !tablet ? View.VISIBLE : View.GONE);
        cardHome.setVisibility(!isStreaming && !tablet ? View.VISIBLE : View.GONE);
        tvLivePreset.setText(now != null ? com.miroir.core.Words.get(this, now.name) : getString(R.string.own_settings));
        tvLivePresetSummary.setText(spec(sizeName(), fpsText(), audioEnabled));

        boolean open = authMode == MiroirService.AuthMode.NONE;
        TextView title = findViewById(R.id.tv_home_access), summary = findViewById(R.id.tv_home_access_summary);
        ImageView icon = findViewById(R.id.iv_home_access);
        title.setText(open ? R.string.home_open : authMode == MiroirService.AuthMode.PIN ? R.string.who_pin : R.string.who_password);
        summary.setText(open ? getString(R.string.home_no_pin) : getString(R.string.section_access));
        title.setTextColor(themeColor(open ? R.attr.appBad : R.attr.appText));
        icon.setImageResource(open ? R.drawable.ic_lock_open : R.drawable.ic_lock);
        icon.setImageTintList(android.content.res.ColorStateList.valueOf(themeColor(open ? R.attr.appBad : R.attr.appTextMuted)));
        findViewById(R.id.btn_add_pin).setVisibility(open ? View.VISIBLE : View.GONE);
        findViewById(R.id.chevron_home_access).setVisibility(open ? View.GONE : View.VISIBLE);
        ((TextView) findViewById(R.id.tv_home_control)).setText(controlLabel());
    }

    /** The composers' rows: the mods that are on, by name. */
    private void refreshMods() {
        layout.setSummary(AdaptiveLayout.MODS, videoPage.summary());
        layout.setSummary(AdaptiveLayout.AUDIO_MODS, audioPage.summary());
    }

    /**
     * Camera bubbles on or off from adb. A new one goes just under the source, right over the
     * screen, so the looks after it change it too.
     */
    private void bubble(boolean on, String value) {
        com.miroir.core.Composer<com.miroir.core.VideoStep> c = videoPage.composer();
        com.miroir.core.ModKind<com.miroir.core.VideoStep> kind = c.kind("bubble");
        if (kind == null) return;
        if (!on) { turnMod(videoPage, "bubble", false, null); return; }
        com.miroir.core.VideoStep first = c.first("bubble");
        if (first == null) c.insert(kind, c.top(), value);
        else c.turn("bubble", true, value == null ? null : first.value() + " " + value);
        videoPage.changedOutside();
    }

    /** The first bubble's corner or size from adb, whether it's on or not. */
    private void bubbleWords(String value) {
        for (com.miroir.core.Composer.Entry<com.miroir.core.VideoStep> e : videoPage.composer().chain()) {
            if (!e.kind.id().equals("bubble")) continue;
            e.step.set(e.step.value() + " " + value);
            videoPage.changedOutside();
            return;
        }
    }

    /** An on bubble shows the second camera: the service opens it then. */
    private boolean secondBubble() {
        for (com.miroir.core.Composer.Entry<com.miroir.core.VideoStep> e : videoPage.composer().chain()) {
            if (e.on && e.kind.id().equals("bubble") && Arrays.asList(e.step.value().split(" ")).contains("second")) return true;
        }
        return false;
    }

    /** The old camera turn from adb: a turn step, just under the source when new; 0 takes every one away. */
    private void turnStep(int degrees) {
        com.miroir.core.Composer<com.miroir.core.VideoStep> c = videoPage.composer();
        com.miroir.core.ModKind<com.miroir.core.VideoStep> kind = c.kind("turn");
        if (kind == null) return;
        if (degrees == 0) {
            for (int i = c.size() - 1; i >= 0; i--) if (c.get(i).kind == kind) c.remove(i);
        } else if (c.first("turn") == null) {
            for (int i = c.size() - 1; i >= 0; i--) if (c.get(i).kind == kind) c.remove(i);
            c.insert(kind, c.top(), String.valueOf(degrees));
        } else {
            c.turn("turn", true, String.valueOf(degrees));
        }
        videoPage.changedOutside();
    }

    /** Whether a gray step is on, as a preset has it. */
    private boolean grayOn() { return videoPage != null && videoPage.composer().on("gray"); }

    /**
     * One kind of mod as one switch, for adb's keys and the presets: on turns its first step on
     * (added when there's none), off turns them all off. False when the build doesn't have it.
     */
    private boolean turnMod(ComposerPage<?> page, String kind, boolean on, String value) {
        if (page == null || page.composer().kind(kind) == null) return false;
        if (page.composer().turn(kind, on, value)) page.changedOutside();
        return true;
    }

    private String controlLabel() {
        switch (controlRights) {
            case REQUEST:   return getString(R.string.control_ask);
            case UNLIMITED: return getString(R.string.control_anyone);
            default:        return getString(R.string.control_off);
        }
    }

    private void onPageChanged() {
        backToStart.setEnabled(layout.page() != AdaptiveLayout.HOME);
        checkWireless();
        // The fields of a page being left keep what was typed in them
        saveFocusedField();
        if (whipPage != null && layout.page() == AdaptiveLayout.WHIP) whipPage.watch();
    }

    /** A choice's name, and below it in smaller grey what it means. */
    private CharSequence twoLines(int name, int hint) {
        android.text.SpannableString s = new android.text.SpannableString(getString(name) + "\n" + getString(hint));
        int start = getString(name).length() + 1;
        s.setSpan(new android.text.style.ForegroundColorSpan(themeColor(R.attr.appTextMuted)), start, s.length(), 0);
        s.setSpan(new android.text.style.RelativeSizeSpan(0.875f), start, s.length(), 0);
        return s;
    }

    private void bindViewsAndListeners() {
        tvStatus          = findViewById(R.id.tv_status);
        tvUrl             = findViewById(R.id.tv_url);
        tvUrlScheme       = findViewById(R.id.tv_url_scheme);
        tvUrlLabel        = findViewById(R.id.tv_url_label);
        tvUrlHint         = findViewById(R.id.tv_url_hint);
        valueQuality     = findViewById(R.id.value_quality);
        valueSize        = findViewById(R.id.value_size);
        valueFps         = findViewById(R.id.value_fps);
        tvFpsHint        = findViewById(R.id.tv_fps_hint);
        nowQuality       = findViewById(R.id.now_quality);
        nowSize          = findViewById(R.id.now_size);
        nowFps           = findViewById(R.id.now_fps);
        barQuality       = findViewById(R.id.bar_quality);
        barSize          = findViewById(R.id.bar_size);
        barFps           = findViewById(R.id.bar_fps);
        btnCodecMjpeg    = findViewById(R.id.btn_codec_mjpeg);
        btnCodecH264     = findViewById(R.id.btn_codec_h264);
        btnCodecH265     = findViewById(R.id.btn_codec_h265);
        // A build with one picture codec offers only that one
        if (MiroirService.codec(MiroirService.CODEC_H264) == null) btnCodecH264.setVisibility(View.GONE);
        if (MiroirService.jpegCodec() == null) btnCodecMjpeg.setVisibility(View.GONE);
        groupAv          = findViewById(R.id.group_av);
        btnAvSync        = findViewById(R.id.btn_av_sync);
        btnAvLowDelay    = findViewById(R.id.btn_av_low_delay);
        btnProfiles[0]   = findViewById(R.id.btn_profile_auto);
        btnProfiles[1]   = findViewById(R.id.btn_profile_baseline);
        btnProfiles[2]   = findViewById(R.id.btn_profile_main);
        btnProfiles[3]   = findViewById(R.id.btn_profile_high);
        blockProfile     = findViewById(R.id.block_profile);
        tvProfileHint    = findViewById(R.id.tv_profile_hint);
        tvSizeHint       = findViewById(R.id.tv_size_hint);
        btnUnitPercent   = findViewById(R.id.btn_unit_percent);
        btnUnitPx        = findViewById(R.id.btn_unit_px);
        btnToggle         = findViewById(R.id.btn_toggle);
        btnShare          = findViewById(R.id.btn_share);
        tvViewers         = findViewById(R.id.tv_viewers);
        tvViewers.setText(viewersTitle(MiroirService.viewers()));
        tvViewers.setOnClickListener(v -> openViewers());
        ViewCompat.replaceAccessibilityAction(tvViewers, androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
            getString(R.string.viewers_show), null);
        ivQrInline        = findViewById(R.id.iv_qr_inline);
        rowUrlActions     = findViewById(R.id.row_url_actions);
        btnPause          = findViewById(R.id.btn_pause);
        btnLight          = findViewById(R.id.btn_light);
        switchAutoRestart = findViewById(R.id.switch_auto_restart);
        editPort          = findViewById(R.id.edit_port);
        groupAuth             = findViewById(R.id.group_auth);
        btnIpDropdown         = findViewById(R.id.btn_ip_dropdown);
        layoutPinRow          = findViewById(R.id.layout_pin_row);
        layoutBasicRow        = findViewById(R.id.layout_basic_row);
        tvPin                 = findViewById(R.id.tv_pin);
        btnTheme              = findViewById(R.id.btn_theme);
        btnPinRegen           = findViewById(R.id.btn_pin_regen);
        btnBasicRegen         = findViewById(R.id.btn_basic_regen);
        editBasicUser         = findViewById(R.id.edit_basic_user);
        editBasicPass         = findViewById(R.id.edit_basic_pass);
        switchHttps            = findViewById(R.id.switch_https);
        layoutCert             = findViewById(R.id.layout_cert);
        tvCertStatus           = findViewById(R.id.tv_cert_status);
        btnCertImport          = findViewById(R.id.btn_cert_import);
        btnCertRemove          = findViewById(R.id.btn_cert_remove);
        btnCertFollow          = findViewById(R.id.btn_cert_follow);
        switchKeepAwake    = findViewById(R.id.switch_keep_awake);
        switchAutoQuality  = findViewById(R.id.switch_auto_quality);
        switchFitViewer    = findViewById(R.id.switch_fit_viewer);
        rowFitViewer       = findViewById(R.id.row_fit_viewer);
        tvAutoNow          = findViewById(R.id.tv_auto_now);
        lockQuality        = findViewById(R.id.btn_lock_quality);
        lockSize           = findViewById(R.id.btn_lock_size);
        lockFps            = findViewById(R.id.btn_lock_fps);
        switchMdns         = findViewById(R.id.switch_mdns);
        switchInternet     = findViewById(R.id.switch_internet);
        switchBoot         = findViewById(R.id.switch_boot);
        tvBootHint         = findViewById(R.id.tv_boot_hint);
        tvNetworksSummary  = findViewById(R.id.tv_networks_summary);
        switchRtsp         = drawn(R.id.switch_rtsp, SwitchCompat.class);
        switchOnvif        = drawn(R.id.switch_onvif, SwitchCompat.class);
        switchBrowsers     = drawn(R.id.switch_browsers, SwitchCompat.class);
        switchDirectLinks  = drawn(R.id.switch_direct_links, SwitchCompat.class);
        tvDirectLinks      = drawn(R.id.tv_direct_links, TextView.class);
        findViewById(R.id.btn_browsers_on).setOnClickListener(v -> switchBrowsers.setChecked(true));
        blockNvrOnvif      = findViewById(R.id.block_nvr_onvif);
        tvRtspAddress      = drawn(R.id.tv_rtsp_address, TextView.class);
        switchMotion       = findViewById(R.id.switch_motion);
        switchNvrControl   = findViewById(R.id.switch_nvr_control);
        // Where the stream goes: only the targets this build has
        switchRtmp         = drawn(R.id.switch_rtmp, SwitchCompat.class);
        editRtmpUrl        = drawn(R.id.edit_rtmp_url, EditText.class);
        editRtmpKey        = drawn(R.id.edit_rtmp_key, EditText.class);
        tvRtmpState        = drawn(R.id.tv_rtmp_state, TextView.class);
        String[] targetIds = {"browsers", "links", "rtsp", "onvif", "rtmp", "whip"};
        int[] targetRows = {R.id.row_target_browsers, R.id.row_target_direct, R.id.row_target_rtsp, R.id.row_target_onvif, R.id.row_target_rtmp, R.id.row_target_whip};
        for (int t = 0; t < targetIds.length; t++) {
            if (com.miroir.core.Modules.find(targetIds[t]) == null) findViewById(targetRows[t]).setVisibility(View.GONE);
        }
        if (MiroirService.whip() != null) whipPage = new WhipPage(this, settings, new WhipPage.Host() {
            @Override public void changed() {
                refreshSummaries();
                applyToStream();
            }
            @Override public boolean last(android.widget.CompoundButton b) { return lastTarget(b); }
            @Override public String state(com.miroir.core.Push p) { return pushStateText(p); }
        });
        if (!Light.ON) pushPage = new PushPage(this, settings, new PushPage.Host() {
            @Override public void changed() {
                refreshSummaries();
                applyToStream();
            }
            @Override public String state(com.miroir.core.Push p) { return pushStateText(p); }
            @Override public void open(String title) { layout.openPush(title); }
        }, findViewById(R.id.row_target_whip));
        tvNvrDetails       = drawn(R.id.tv_nvr_details, TextView.class);
        tvMotionNow        = findViewById(R.id.tv_motion_now);
        valueMotionSensitivity = findViewById(R.id.value_motion_sensitivity);
        valueMotionHold    = findViewById(R.id.value_motion_hold);
        blockOnvif         = drawn(R.id.block_onvif, LinearLayout.class);
        blockMotion        = findViewById(R.id.block_motion);
        barMotionSensitivity = findViewById(R.id.bar_motion_sensitivity);
        barMotionHold      = findViewById(R.id.bar_motion_hold);
        switchShareDiagnostics = findViewById(R.id.switch_share_diagnostics);
        switchAdbProtection    = findViewById(R.id.switch_adb_protection);
        tvQualityLabel     = findViewById(R.id.tv_quality_label);
        tvVideoCodecHint   = findViewById(R.id.tv_video_codec_hint);
        blockReady         = findViewById(R.id.block_ready);
        rowStatus          = findViewById(R.id.row_status);
        cardStream         = findViewById(R.id.card_stream);
        cardHome           = findViewById(R.id.card_home);
        cardLivePreset     = findViewById(R.id.card_live_preset);
        layoutPresets      = findViewById(R.id.layout_presets);
        blockPin           = findViewById(R.id.block_pin);
        tvPinThen          = findViewById(R.id.tv_pin_then);
        tvPinBig           = findViewById(R.id.tv_pin_big);
        tvLivePreset       = findViewById(R.id.tv_live_preset);
        tvLivePresetSummary = findViewById(R.id.tv_live_preset_summary);
        // A debug build is named after its commit, which takes no "v"
        ((TextView) findViewById(R.id.tv_version)).setText(BuildConfig.DEBUG ? BuildConfig.VERSION_NAME
            : getString(R.string.version_label, BuildConfig.VERSION_NAME));
        for (com.miroir.core.AppFeature f : com.miroir.core.Modules.of(com.miroir.core.AppFeature.class)) f.decorate("version", findViewById(R.id.tv_version));
        findViewById(R.id.tv_github).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/P6g9YHK6/Miroir")));
            } catch (Exception ignored) {
            }
        });

        findViewById(R.id.tv_licenses).setOnClickListener(v -> Licenses.show(this));
        if (!Light.ON) {
            // Its page is in Full alone
            View plugins = findViewById(R.id.row_plugins);
            plugins.setVisibility(View.VISIBLE);
            plugins.setOnClickListener(v -> startActivity(new Intent().setClassName(this, "com.miroir.PluginsActivity")));
        }

        // Before the picture controls: RTSP holds the stream in H.264
        rtspEnabled = settings.getBoolean(Settings.KEY_RTSP, false);
        rtmpEnabled = !Light.ON && com.miroir.core.Modules.find("rtmp") != null && settings.getBoolean(Settings.KEY_RTMP, false);
        // First: the summaries the others refresh name the mods
        setupComposers();
        setupQuality();
        setupFps();
        setupAudio();
        setupResolution();
        setupCodecs();
        setupPort();
        setupAutoRestart();
        setupAuth();
        setupHttps();
        setupControl();
        setupKeepAwake();
        setupAutoQuality();
        if (!Light.ON) cameraSource = new CameraSource(this, settings, new CameraSource.Host() {
            @Override public void askCamera(androidx.core.util.Consumer<Boolean> then) {
                if (ActivityCompat.checkSelfPermission(MainActivity.this, android.Manifest.permission.CAMERA)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED) { then.accept(true); return; }
                cameraAnswer = then;
                cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA);
            }
            @Override public void changed() {
                refreshSummaries();
                refreshSourceNames();
                applyToStream();
                refreshBootHint();
                // From the camera alone to anything with the screen: that needs screen capture now
                if (isStreaming && MiroirService.isCameraOnly() && cameraSource.mode() != Compositor.INSTEAD) launchCapturePermission();
            }
            @Override public int color(int attr) { return themeColor(attr); }
            @Override public boolean bubbles() { return videoPage.composer().on("bubble"); }
            @Override public boolean noPicture() { return soundOnly; }
            @Override public void pictureBack() { MainActivity.this.pictureBack(); }
            @Override public boolean secondBubble() { return MainActivity.this.secondBubble(); }
            @Override public void bubble(boolean on, String value) { MainActivity.this.bubble(on, value); }
            @Override public void bubbleWords(String value) { MainActivity.this.bubbleWords(value); }
            @Override public void turn(int degrees) { turnStep(degrees); }
        });
        setupPictureSource();
        // Made before the Picture page's source: its row names it now
        refreshSourceNames();
        if (!Light.ON) castPage = new TvPage(this, MiroirService.ACTION_CASTS_CHANGED, new TvPage.Caster() {
            @Override public void castTo(String kind, String host, int port, String name) { MainActivity.this.castTo(kind, host, port, name); }
            @Override public void stopCast(String host) { MainActivity.this.stopCast(host); }
        }, this::refreshSummaries);
        diagnosticsPage = new DiagnosticsPage(this, new DiagnosticsPage.Host() {
            @Override public boolean streaming() { return isStreaming; }
            @Override public boolean sound() { return audioEnabled && MiroirService.canRecordSound(); }
            @Override public int color(int attr) { return themeColor(attr); }
            @Override public void changed() { layout.setSummary(AdaptiveLayout.DIAGNOSTICS, diagnosticsPage.summary()); }
        });
        setupMdns();
        setupNetworks();
        setupNvr();
        setupRtmp();
        setupIps();
        setupThemePicker();
        refreshSummaries();

        setupPresets();
        findViewById(R.id.row_live_preset).setOnClickListener(v -> layout.open(AdaptiveLayout.PICTURE));
        // Who can watch and remote control are on the Browsers page now
        findViewById(R.id.row_home_access).setOnClickListener(v -> layout.open(AdaptiveLayout.BROWSERS));
        findViewById(R.id.row_home_control).setOnClickListener(v -> layout.open(AdaptiveLayout.BROWSERS));
        findViewById(R.id.row_home_control).setVisibility(getResources().getBoolean(R.bool.control_supported) ? View.VISIBLE : View.GONE);
        findViewById(R.id.btn_add_pin).setOnClickListener(v -> setAuthMode(MiroirService.AuthMode.PIN));
        findViewById(R.id.btn_copy).setOnClickListener(v -> copyUrl());
        View https = findViewById(R.id.btn_control_https);
        https.setOnClickListener(v -> switchHttps.setChecked(true));
        // "Turn on" alone is also the accessibility button's name
        https.setContentDescription(getString(R.string.summary_pair, getString(R.string.control_turn_on), getString(R.string.https_label)));
        refreshHome();

        btnToggle.setOnClickListener(v -> { if (isStreaming) stopStreaming(); else requestCapturePermission(); });
        btnPause.setOnClickListener(v -> startService(new Intent(this, MiroirService.class)
            .setAction(MiroirService.isPaused() ? MiroirService.ACTION_RESUME : MiroirService.ACTION_PAUSE)));
        btnLight.setOnClickListener(v -> startService(new Intent(this, MiroirService.class).setAction(MiroirService.ACTION_LIGHT)));
        tvUrl.setOnClickListener(v -> shareUrl());
        tvUrl.setOnLongClickListener(v -> { openInBrowser(); return true; });
        ((View) tvUrl.getParent()).addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitUrl());
        ivQrInline.setOnClickListener(v -> showQrCode());
        btnShare.setOnClickListener(v -> shareUrl());
    }

    private void setupQuality() {
        selectedQuality = Math.max(10, Math.min(100, settings.getInt(Settings.KEY_QUALITY, 70)));
        barQuality.setListener(this::setQuality);
        valueQuality.setOnClickListener(v -> askNumbers(tvQualityLabel.getText(), new int[]{selectedQuality}, 10, 100,
            getString(R.string.value_range, getString(R.string.percent, 10), getString(R.string.percent, 100)),
            n -> setQuality(n[0])));
    }

    private void setQuality(int quality) {
        selectedQuality = quality;
        settings.putInt(Settings.KEY_QUALITY, quality);
        applyToStream();
        refreshPictureViews();
        refreshSummaries();
    }

    private void setupFps() {
        selectedFps = settings.getInt(Settings.KEY_FPS, 24);
        frameMs = Math.max(0, settings.getInt(Settings.KEY_FRAME_MS, 0));
        String[] labels = new String[FPS_STOPS.length];
        for (int i = 0; i < labels.length; i++) labels[i] = String.valueOf(FPS_STOPS[i]);
        barFps.setStops(FPS_STOPS, labels);
        barFps.setListener(this::setFps);
        valueFps.setOnClickListener(v -> askFrameRate());
    }

    private void setFps(int fps) {
        selectedFps = fps;
        frameMs = 0;
        settings.putInt(Settings.KEY_FPS, fps);
        settings.putInt(Settings.KEY_FRAME_MS, 0);
        applyToStream();
        refreshPictureViews();
        refreshSummaries();
    }

    /** A rate in hundredths of a frame a second: below one, a frame every so many seconds. */
    private void setFrameRate(int centi) {
        if (centi >= 100) { setFps(Math.round(centi / 100f)); return; }
        frameMs = FrameRate.frameMs(centi);
        settings.putInt(Settings.KEY_FRAME_MS, frameMs);
        applyToStream();
        refreshPictureViews();
        refreshSummaries();
    }

    /** The whole frame rate the stream runs at: 1 below one a second, which frameMs paces. */
    private int fpsNow() { return frameMs > 0 ? 1 : selectedFps; }

    /** "24 fps" or "0.2 fps". */
    private String fpsText() {
        return frameMs > 0 ? getString(R.string.fps_decimal, FrameRate.text(FrameRate.centi(frameMs), Locale.getDefault()))
            : getString(R.string.fps_value, selectedFps);
    }

    /** The box for typing a frame rate, which takes decimals for one below a frame a second. */
    private void askFrameRate() {
        float dp = getResources().getDisplayMetrics().density;
        EditText f = new EditText(this);
        f.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        // Some keyboards type a comma for the decimal point, which the number type alone refuses
        f.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789.,"));
        f.setSingleLine();
        f.setGravity(android.view.Gravity.CENTER);
        f.setMinHeight(Math.round(48 * dp));
        f.setText(frameMs > 0 ? FrameRate.text(FrameRate.centi(frameMs), Locale.getDefault()) : String.valueOf(selectedFps));
        f.setSelectAllOnFocus(true);
        f.setImeOptions(EditorInfo.IME_ACTION_DONE);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(Math.round(20 * dp), Math.round(8 * dp), Math.round(20 * dp), 0);
        box.addView(f);
        String range = getString(R.string.fps_invalid, MAX_FPS);
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.frame_rate_label)
            .setMessage(range)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        Runnable done = () -> {
            int centi = FrameRate.parse(f.getText().toString());
            if (centi < 0) {
                f.setError(range);
                f.requestFocus();
                return;
            }
            dialog.dismiss();
            setFrameRate(centi);
        };
        f.setOnEditorActionListener((v, action, e) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            done.run();
            return true;
        });
        if (dialog.getWindow() != null)
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> done.run());
        f.requestFocus();
    }

    private interface Typed { void apply(int[] values); }

    /**
     * A box with the number pad to type a value, or a width and a height, from {@code min} to
     * {@code max}. {@code range} says so, and shows again on a number outside it.
     */
    private void askNumbers(CharSequence title, int[] current, int min, int max, String range, Typed typed) {
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(Math.round(20 * dp), Math.round(8 * dp), Math.round(20 * dp), 0);
        EditText[] fields = new EditText[current.length];
        for (int i = 0; i < fields.length; i++) {
            EditText f = new EditText(this);
            f.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            f.setSingleLine();
            f.setGravity(android.view.Gravity.CENTER);
            f.setMinHeight(Math.round(48 * dp));
            f.setText(String.valueOf(current[i]));
            f.setSelectAllOnFocus(true);
            f.setImeOptions(i == fields.length - 1 ? EditorInfo.IME_ACTION_DONE : EditorInfo.IME_ACTION_NEXT);
            if (fields.length == 2) f.setHint(i == 0 ? R.string.width : R.string.height);
            if (i > 0) {
                TextView times = new TextView(this);
                times.setText(R.string.times);
                times.setPadding(Math.round(8 * dp), 0, Math.round(8 * dp), 0);
                times.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(times);
            }
            row.addView(f, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            fields[i] = f;
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(range)
            .setView(row)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        Runnable done = () -> {
            int[] values = new int[fields.length];
            for (int i = 0; i < fields.length; i++) {
                values[i] = number(fields[i]);
                if (values[i] < min || values[i] > max) {
                    fields[i].setError(range);
                    fields[i].requestFocus();
                    return;
                }
            }
            dialog.dismiss();
            typed.apply(values);
        };
        fields[fields.length - 1].setOnEditorActionListener((v, action, e) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            done.run();
            return true;
        });
        if (dialog.getWindow() != null)
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        // Set once shown, so OK can keep the box open for a number out of range
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> done.run());
        fields[0].requestFocus();
    }

    private void highlight(Button choice, boolean picked) {
        choice.setBackgroundColor(themeColor(picked ? R.attr.appPrimary : R.attr.appSurfaceAlt));
        choice.setTextColor(themeColor(picked ? R.attr.appOnPrimary : R.attr.appText));
        choice.setSelected(picked);
    }

    private void setupAudio() {
        soundOnly = MiroirService.canRecordSound() && settings.getBoolean(Settings.KEY_SOUND_ONLY, false);
        // Never both None: the picture's None keeps the sound
        audioEnabled = soundOnly || settings.getBoolean(Settings.KEY_AUDIO_ENABLED, true);
        soundPage = new SoundPage(this, settings, new SoundPage.Host() {
            @Override public void changed() {
                refreshCodecViews();
                refreshSourceNames();
                applyToStream();
            }
            @Override public void askMic() {
                if (isStreaming && audioEnabled && !canRecordAudio()) audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO);
            }
            @Override public boolean streaming() { return isStreaming; }
            @Override public boolean audioOn() { return audioEnabled; }
            @Override public boolean setAudio(boolean on) { return MainActivity.this.setAudio(on); }
            @Override public void highlight(Button b, boolean picked) { MainActivity.this.highlight(b, picked); }
        });
        // Low delay unless asked: in sync, the picture comes 100 to 200 ms later
        avMode = MiroirService.AV_SYNC.equals(settings.getString(Settings.KEY_AV_MODE, MiroirService.AV_LOW_DELAY))
            ? MiroirService.AV_SYNC : MiroirService.AV_LOW_DELAY;
        btnAvSync.setOnClickListener(v -> setAvMode(MiroirService.AV_SYNC));
        btnAvLowDelay.setOnClickListener(v -> setAvMode(MiroirService.AV_LOW_DELAY));
        soundPage.refresh();
        refreshPictureSource();
        refreshAvViews();
    }

    /**
     * Sound on from a source, or off: the sound's None. Off is refused while the picture is None
     * too, as nothing would be left to send.
     */
    private boolean setAudio(boolean on) {
        if (!on && soundOnly) {
            Toast.makeText(this, R.string.both_none_refused, Toast.LENGTH_SHORT).show();
            return false;
        }
        boolean changed = audioEnabled != on;
        audioEnabled = on;
        if (changed) {
            settings.putBoolean(Settings.KEY_AUDIO_ENABLED, on);
            // Otherwise asked for when a stream starts
            if (on && isStreaming && !canRecordAudio()) audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO);
            else applyToStream();
        }
        soundPage.refresh();
        refreshSourceNames();
        refreshAvViews();
        refreshSummaries();
        return true;
    }

    /** Where the sound comes from, as this phone can give the Sound page's pick. */
    private String soundSource() {
        return MiroirService.soundSourceFor(soundPage.ends().source());
    }

    /** Sound only from the microphone needs nothing of the screen. */
    private boolean micAlone() {
        return soundOnly && audioEnabled && SoundEnds.MIC.equals(soundSource());
    }

    private void setAvMode(String mode) {
        if (mode.equals(avMode)) return;
        avMode = mode;
        settings.putString(Settings.KEY_AV_MODE, mode);
        applyToStream();
        refreshAvViews();
    }

    /** Only a choice with both a picture in H.264 and sound to go with it. */
    private void refreshAvViews() {
        if (diagnosticsPage != null) diagnosticsPage.refresh();
        if (groupAv == null) return;
        groupAv.setVisibility(h264Now() && audioEnabled && !soundOnly && MiroirService.canRecordSound() ? View.VISIBLE : View.GONE);
        highlight(btnAvSync, MiroirService.AV_SYNC.equals(avMode));
        highlight(btnAvLowDelay, MiroirService.AV_LOW_DELAY.equals(avMode));
    }

    /**
     * The picture's None, kept as sound only: no picture is drawn or sent. Refused while the sound
     * is None too, as nothing would be left to send.
     */
    private boolean setSoundOnly(boolean on) {
        if (on && !audioEnabled) {
            Toast.makeText(this, R.string.both_none_refused, Toast.LENGTH_SHORT).show();
            return false;
        }
        if (soundOnly == on) return true;
        soundOnly = on;
        settings.putBoolean(Settings.KEY_SOUND_ONLY, on);
        applyToStream();
        refreshPictureSource();
        refreshSourceNames();
        refreshAvViews();
        refreshSummaries();
        return true;
    }

    /** Screen or Camera picked: a picture again. */
    private void pictureBack() { setSoundOnly(false); }

    /**
     * The Picture page's source row: Screen, Camera where there's one, None. CameraSource draws the
     * first two; the codec cards stay, greyed, with None.
     */
    private void refreshPictureSource() {
        if (cameraSource != null) cameraSource.refresh();
        else highlight(findViewById(R.id.btn_source_screen), !soundOnly);
        highlight(findViewById(R.id.btn_source_none), soundOnly);
        findViewById(R.id.tv_picture_none_hint).setVisibility(soundOnly ? View.VISIBLE : View.GONE);
        findViewById(R.id.card_picture_quality).setAlpha(soundOnly ? 0.38f : 1f);
        findViewById(R.id.card_picture_codec).setAlpha(soundOnly ? 0.38f : 1f);
    }

    /** Most TVs, and some phones, have no camera: nothing to set up then. */
    private boolean hasCamera() {
        return MiroirService.cameraModule() != null
            && getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY);
    }

    /** None is offered where sound can be sent without the picture: Android 10+, or a microphone. */
    private void setupPictureSource() {
        Button none = findViewById(R.id.btn_source_none);
        none.setVisibility(MiroirService.canRecordSound() ? View.VISIBLE : View.GONE);
        none.setOnClickListener(v -> setSoundOnly(true));
        boolean camera = cameraSource != null && hasCamera();
        if (!camera) findViewById(R.id.btn_source_camera).setVisibility(View.GONE);
        if (cameraSource == null) {
            findViewById(R.id.block_lens).setVisibility(View.GONE);
            findViewById(R.id.tv_source_hint).setVisibility(View.GONE);
            findViewById(R.id.btn_source_screen).setOnClickListener(v -> pictureBack());
        }
        // Only Screen left: nothing to pick
        if (!MiroirService.canRecordSound() && !camera) findViewById(R.id.card_source).setVisibility(View.GONE);
        refreshPictureSource();
    }

    private void setupHttps() {
        // Kept between launches. A phone whose keystore can't serve the built-in certificate
        // streams over HTTP instead, and the switch turns off to match
        httpsEnabled = !Light.ON && settings.getBoolean(Settings.KEY_HTTPS_ENABLED, false);
        switchHttps.setChecked(httpsEnabled);
        layoutCert.setVisibility(httpsEnabled ? View.VISIBLE : View.GONE);
        switchHttps.setOnCheckedChangeListener((btn, checked) -> {
            boolean changed = httpsEnabled != checked;
            httpsEnabled = checked;
            if (changed) settings.putBoolean(Settings.KEY_HTTPS_ENABLED, checked);
            // An imported certificate brings its own host names
            if (changed && isStreaming) currentHost = defaultHost();
            applyToStream();
            layoutCert.setVisibility(checked ? View.VISIBLE : View.GONE);
            refreshSummaries();
            refreshControlViews();
        });

        if (Light.ON) return;
        // Some file managers label .p12/.pfx files with no or a generic type
        String[] types = {"application/x-pkcs12", "application/pkcs12", "application/octet-stream", "*/*"};
        btnCertImport.setOnClickListener(v -> certPicker.launch(types));
        btnCertFollow.setOnClickListener(v -> certFilePicker.launch(types));
        btnCertRemove.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle(R.string.cert_remove_title)
            .setMessage(R.string.cert_remove_message)
            .setPositiveButton(R.string.remove, (d, w) -> { MiroirService.access().removeCertificate(this); refreshCertViews(); applyToStream(); })
            .setNegativeButton(android.R.string.cancel, null)
            .show());
        refreshCertViews();
    }

    /** {@code follow} keeps using that file from then on, instead of importing a copy of it. */
    private void askCertPassword(Uri uri, boolean follow) {
        EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint(R.string.cert_password_hint);
        LinearLayout box = new LinearLayout(this);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
            .setTitle(R.string.cert_password_title)
            .setMessage(follow ? getString(R.string.cert_follow_hint) : null)
            .setView(box)
            .setPositiveButton(follow ? R.string.cert_follow : R.string.cert_import_button,
                (d, w) -> importCert(uri, input.getText().toString(), follow))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void importCert(Uri uri, String password, boolean follow) {
        // .p12 key derivation can take a moment
        new Thread(() -> {
            String error = null;
            com.miroir.core.ImportedCertificate info = null;
            try {
                if (follow) {
                    info = MiroirService.access().followCertificate(this, uri, password);
                } else try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new java.io.IOException("Couldn't open the file");
                    info = MiroirService.access().installCertificate(this, in, password);
                    MiroirService.access().unfollowCertificate(this);
                }
            } catch (Exception e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            final String err = error;
            final com.miroir.core.ImportedCertificate result = info;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (err != null) {
                    new AlertDialog.Builder(this)
                        .setTitle(R.string.cert_import_failed)
                        .setMessage(err)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
                } else {
                    Toast.makeText(this, getString(R.string.cert_imported, result.subject), Toast.LENGTH_SHORT).show();
                    refreshCertViews();
                    applyToStream();
                }
            });
        }, "CertImport").start();
    }

    private void refreshCertViews() {
        if (Light.ON) return;
        com.miroir.core.ImportedCertificate info = MiroirService.access().certificate(this);
        if (info == null) {
            tvCertStatus.setText(R.string.cert_self_signed);
            tvCertStatus.setTextColor(themeColor(R.attr.appTextMuted));
            btnCertRemove.setVisibility(View.GONE);
            btnCertImport.setText(R.string.cert_import);
            return;
        }
        String until = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(info.notAfter);
        StringBuilder text = new StringBuilder(info.subject).append('\n')
            .append(getString(info.isExpired() ? R.string.cert_expired_on : R.string.cert_valid_until, until));
        if (!info.names.isEmpty()) {
            text.append('\n').append(getString(R.string.cert_covers, android.text.TextUtils.join(", ", info.names)));
        }
        String followed = MiroirService.access().followedCertificate(this), problem = MiroirService.access().certificateProblem();
        if (followed != null) {
            text.append('\n').append(problem == null ? getString(R.string.cert_following, followed)
                : getString(R.string.cert_follow_problem, followed, problem));
        }
        tvCertStatus.setText(text);
        tvCertStatus.setTextColor(themeColor(info.isExpired() || (followed != null && problem != null) ? R.attr.appBad : R.attr.appGood));
        btnCertRemove.setVisibility(View.VISIBLE);
        btnCertImport.setText(R.string.cert_replace);
    }

    /** A followed file can have changed while nothing was looking. */
    private void checkCertFile() {
        if (Light.ON) return;
        if (MiroirService.access().followedCertificate(this) == null) return;
        new Thread(() -> {
            boolean changed = MiroirService.access().refreshCertificate(this);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                refreshCertViews();
                if (changed) applyToStream();
            });
        }, "CertCheck").start();
    }

    /** URL host on start: prefer an address the imported certificate covers. */
    private String defaultHost() {
        List<String> certNames = certHostNames();
        List<String> ips = getAllLocalIps();
        for (String n : certNames) if (ips.contains(n)) return n;
        for (String n : certNames) if (!n.matches("[0-9.]+") && !n.contains(":")) return n;
        return getLocalIpAddress();
    }

    /** Host names the imported certificate covers (wildcards can't be opened directly). */
    private List<String> certHostNames() {
        List<String> names = new ArrayList<>();
        if (!httpsEnabled) return names;
        com.miroir.core.ImportedCertificate info = MiroirService.access().certificate(this);
        if (info == null) return names;
        for (String n : info.names) if (!n.startsWith("*")) names.add(n);
        return names;
    }

    private void setupAutoQuality() {
        autoQuality = settings.getBoolean(Settings.KEY_AUTO_QUALITY, false);
        switchAutoQuality.setChecked(autoQuality);
        refreshPictureViews();
        switchAutoQuality.setOnCheckedChangeListener((btn, checked) -> {
            autoQuality = checked;
            settings.putBoolean(Settings.KEY_AUTO_QUALITY, checked);
            refreshPictureViews();
            refreshLocks();
            applyToStream();
        });
        fitViewer = settings.getBoolean(Settings.KEY_FIT_VIEWER, false);
        switchFitViewer.setChecked(fitViewer);
        switchFitViewer.setOnCheckedChangeListener((btn, checked) -> {
            fitViewer = checked;
            settings.putBoolean(Settings.KEY_FIT_VIEWER, checked);
            applyToStream();
        });
        autoLocks = settings.getInt(Settings.KEY_AUTO_LOCKS, 0);
        ImageButton[] locks = {lockQuality, lockSize, lockFps};
        int[] bits = {AutoQuality.QUALITY, AutoQuality.SIZE, AutoQuality.FPS};
        for (int i = 0; i < 3; i++) {
            int bit = bits[i];
            locks[i].setOnClickListener(v -> {
                // Locked by another setting: say why rather than do nothing
                if ((forcedLocks() & bit) != 0) { v.performLongClick(); return; }
                autoLocks ^= bit;
                settings.putInt(Settings.KEY_AUTO_LOCKS, autoLocks);
                refreshLocks();
                applyToStream();
            });
        }
        refreshLocks();
    }

    /** What auto quality can't change because of other settings: pixels, or H.264's frame rate. */
    private int forcedLocks() {
        return MiroirService.forcedLocks(sizePx, h264Now(), frameMs > 0);
    }

    /** The locks show while auto quality is on, closed for what it leaves as set. */
    private void refreshLocks() {
        if (lockQuality == null) return;
        int forced = forcedLocks();
        lock(lockQuality, AutoQuality.QUALITY, forced, R.string.lock_quality_kept, R.string.lock_quality_free, 0);
        lock(lockSize, AutoQuality.SIZE, forced, R.string.lock_size_kept, R.string.lock_size_free, R.string.lock_size_forced);
        lock(lockFps, AutoQuality.FPS, forced, R.string.lock_fps_kept, R.string.lock_fps_free, R.string.lock_fps_forced);
        refreshAutoNow();
    }

    private void lock(ImageButton b, int bit, int forced, int kept, int free, int why) {
        boolean isForced = (forced & bit) != 0, locked = isForced || (autoLocks & bit) != 0;
        b.setVisibility(autoQuality ? View.VISIBLE : View.GONE);
        b.setImageResource(locked ? R.drawable.ic_lock : R.drawable.ic_lock_open);
        androidx.core.widget.ImageViewCompat.setImageTintList(b, ColorStateList.valueOf(
            themeColor(locked && !isForced ? R.attr.appPrimary : R.attr.appTextMuted)));
        // Dimmed, but still there to say why when touched
        b.setAlpha(isForced ? .5f : 1f);
        String text = getString(isForced ? why : locked ? kept : free);
        b.setContentDescription(text);
        androidx.appcompat.widget.TooltipCompat.setTooltipText(b, text);
        b.setSelected(locked);
    }

    /** With auto quality on: what each value is at now, or that nothing is left to change. */
    private void refreshAutoNow() {
        if (tvAutoNow == null || barQuality == null) return;
        boolean live = autoQuality && isStreaming && MiroirService.autoQualityNow() >= 0;
        int quality = live ? MiroirService.autoQualityNow() : -1, percent = live && !sizePx ? MiroirService.autoPercentNow() : -1,
            fps = live ? MiroirService.autoFpsNow() : -1;
        showNow(nowQuality, barQuality, valueQuality, tvQualityLabel.getText().toString(), AutoQuality.QUALITY, selectedQuality, quality,
            AutoQuality.FLOOR, quality >= 0 ? qualityName(quality) : "");
        showNow(nowSize, barSize, valueSize, getString(R.string.resolution_label), AutoQuality.SIZE, sizePx ? 0 : sizePercent, percent,
            AutoQuality.SIZE_FLOOR, getString(R.string.percent, Math.max(0, percent)));
        showNow(nowFps, barFps, valueFps, getString(R.string.frame_rate_label), AutoQuality.FPS, fpsNow(), fps,
            Math.max(AutoQuality.FPS_FLOOR, (fpsNow() + 1) / 2), getString(R.string.fps_value, Math.max(0, fps)));
        // Only where it can act: a share of the screen auto may change, in MJPEG
        if (rowFitViewer != null) rowFitViewer.setVisibility(autoQuality && !sizePx && !h264Now()
            && ((autoLocks | forcedLocks()) & AutoQuality.SIZE) == 0 ? View.VISIBLE : View.GONE);
        if (!sizePx && tvSizeHint != null) {
            int[] sent = streamSize(percentSent());
            setIfChanged(tvSizeHint, getString(R.string.size_follows, getString(R.string.size_value, sent[0], sent[1])));
        }
        boolean allLocked = autoQuality && ((autoLocks | forcedLocks()) & 7) == 7;
        if (allLocked) setIfChanged(tvAutoNow, getString(R.string.auto_all_locked));
        tvAutoNow.setVisibility(allLocked ? View.VISIBLE : View.GONE);
    }

    private void setupKeepAwake() {
        keepAwake = settings.getBoolean(Settings.KEY_KEEP_AWAKE, true);
        switchKeepAwake.setChecked(keepAwake);
        switchKeepAwake.setOnCheckedChangeListener((btn, checked) -> {
            keepAwake = checked;
            refreshKeepScreenOn();
            settings.putBoolean(Settings.KEY_KEEP_AWAKE, checked);
            applyToStream();
        });
    }

    /**
     * The Security camera screen: RTSP and ONVIF for NVRs and camera apps (both off until asked
     * for), motion detection, what an NVR may control, and the date stamp.
     */
    private void setupNvr() {
        onvifEnabled = settings.getBoolean(Settings.KEY_ONVIF, false);
        // Light has only browsers
        browsersEnabled = Light.ON || settings.getBoolean(Settings.KEY_BROWSERS, true);
        // Unset after the update: as Browsers was, so apps that open an address keep working
        directLinksEnabled = Light.ON || settings.getBoolean(Settings.KEY_DIRECT_LINKS, browsersEnabled);
        motionEnabled = settings.getBoolean(Settings.KEY_MOTION, false);
        motionSensitivity = Math.max(1, Math.min(100, settings.getInt(Settings.KEY_MOTION_SENSITIVITY, 50)));
        motionHold = Math.max(1, Math.min(600, settings.getInt(Settings.KEY_MOTION_HOLD, 5)));
        nvrControlEnabled = settings.getBoolean(Settings.KEY_NVR_CONTROL, true);
        switchBrowsers.setChecked(browsersEnabled);
        switchDirectLinks.setChecked(directLinksEnabled);
        tvDirectLinks.setVisibility(directLinksEnabled ? View.VISIBLE : View.GONE);
        switchRtsp.setChecked(rtspEnabled);
        switchOnvif.setChecked(onvifEnabled);
        switchMotion.setChecked(motionEnabled);
        switchNvrControl.setChecked(nvrControlEnabled);
        tvRtspAddress.setVisibility(rtspEnabled ? View.VISIBLE : View.GONE);
        refreshNvrBlocks();
        switchBrowsers.setOnCheckedChangeListener((btn, checked) -> {
            if (!checked && lastTarget(btn)) return;
            browsersEnabled = checked;
            settings.putBoolean(Settings.KEY_BROWSERS, checked);
            refreshSummaries();
            applyToStream();
        });
        switchDirectLinks.setOnCheckedChangeListener((btn, checked) -> {
            if (!checked && lastTarget(btn)) return;
            directLinksEnabled = checked;
            settings.putBoolean(Settings.KEY_DIRECT_LINKS, checked);
            tvDirectLinks.setVisibility(checked ? View.VISIBLE : View.GONE);
            refreshSummaries();
            applyToStream();
        });
        switchRtsp.setOnCheckedChangeListener((btn, checked) -> {
            if (!checked && lastTarget(btn)) return;
            rtspEnabled = checked;
            settings.putBoolean(Settings.KEY_RTSP, checked);
            tvRtspAddress.setVisibility(checked ? View.VISIBLE : View.GONE);
            refreshLocks();
            refreshCodecViews();
            refreshSummaries();
            applyToStream();
        });
        switchOnvif.setOnCheckedChangeListener((btn, checked) -> {
            if (!checked && lastTarget(btn)) return;
            onvifEnabled = checked;
            settings.putBoolean(Settings.KEY_ONVIF, checked);
            refreshNvrBlocks();
            refreshSummaries();
            applyToStream();
        });
        switchMotion.setOnCheckedChangeListener((btn, checked) -> {
            motionEnabled = checked;
            settings.putBoolean(Settings.KEY_MOTION, checked);
            tvMotionNow.setText(R.string.motion_waiting);
            barMotionSensitivity.setNow(-1, -1);
            refreshNvrBlocks();
            refreshSummaries();
            applyToStream();
        });
        switchNvrControl.setOnCheckedChangeListener((btn, checked) -> {
            nvrControlEnabled = checked;
            settings.putBoolean(Settings.KEY_NVR_CONTROL, checked);
            applyToStream();
        });

        String[] sensitivityLabels = new String[MOTION_SENSITIVITY_STOPS.length];
        java.util.Arrays.fill(sensitivityLabels, "");
        sensitivityLabels[0] = getString(R.string.motion_sensitivity_low);
        sensitivityLabels[sensitivityLabels.length - 1] = getString(R.string.motion_sensitivity_high);
        barMotionSensitivity.setStops(MOTION_SENSITIVITY_STOPS, sensitivityLabels);
        barMotionSensitivity.setListener(this::setMotionSensitivity);
        String[] holdLabels = new String[MOTION_HOLD_STOPS.length];
        for (int i = 0; i < holdLabels.length; i++) holdLabels[i] = getString(R.string.motion_hold_value, MOTION_HOLD_STOPS[i]);
        barMotionHold.setStops(MOTION_HOLD_STOPS, holdLabels);
        barMotionHold.setListener(this::setMotionHold);
        showMotionValues();
        refreshRtspAddress();
    }

    private void setMotionSensitivity(int s) {
        motionSensitivity = s;
        settings.putInt(Settings.KEY_MOTION_SENSITIVITY, s);
        showMotionValues();
        applyToStream();
    }

    private void setMotionHold(int seconds) {
        motionHold = seconds;
        settings.putInt(Settings.KEY_MOTION_HOLD, seconds);
        showMotionValues();
        applyToStream();
    }

    private void showMotionValues() {
        barMotionSensitivity.setValue(motionSensitivity);
        valueMotionSensitivity.setText(String.valueOf(motionSensitivity));
        barMotionHold.setValue(motionHold);
        valueMotionHold.setText(getString(R.string.motion_hold_value, motionHold));
        barMotionSensitivity.setContentDescription(getString(R.string.motion_sensitivity_label));
        barMotionHold.setContentDescription(getString(R.string.motion_hold_label));
        ViewCompat.setStateDescription(barMotionSensitivity, valueMotionSensitivity.getText());
        ViewCompat.setStateDescription(barMotionHold, valueMotionHold.getText());
        valueMotionSensitivity.setContentDescription(getString(R.string.summary_pair,
            getString(R.string.motion_sensitivity_label), valueMotionSensitivity.getText()));
        valueMotionHold.setContentDescription(getString(R.string.summary_pair,
            getString(R.string.motion_hold_label), valueMotionHold.getText()));
    }

    /** RTMP's page: on with the stream, the server's address and the stream key, and how it goes. */
    private void setupRtmp() {
        rtmpUrl = settings.getString(Settings.KEY_RTMP_URL, "");
        rtmpKey = settings.getString(Settings.KEY_RTMP_KEY, "");
        editRtmpUrl.setText(rtmpUrl);
        editRtmpKey.setText(rtmpKey);
        switchRtmp.setChecked(rtmpEnabled);
        switchRtmp.setOnCheckedChangeListener((btn, checked) -> {
            if (checked) saveRtmpFields();
            if (checked && !rtmpAddressOk()) {
                btn.post(() -> btn.setChecked(false));
                Toast.makeText(this, R.string.rtmp_bad_url, Toast.LENGTH_SHORT).show();
                return;
            }
            if (!checked && lastTarget(btn)) return;
            rtmpEnabled = checked;
            settings.putBoolean(Settings.KEY_RTMP, checked);
            refreshCodecViews();
            refreshSummaries();
            refreshRtmpState();
            applyToStream();
        });
        // Taken when typing ends, not at each letter: every change connects again
        TextView.OnEditorActionListener done = (v, action, e) -> { saveRtmpFields(); return false; };
        View.OnFocusChangeListener left = (v, focused) -> { if (!focused) saveRtmpFields(); };
        for (EditText e : new EditText[]{editRtmpUrl, editRtmpKey}) {
            e.setOnEditorActionListener(done);
            e.setOnFocusChangeListener(left);
        }
        refreshRtmpState();
    }

    /** The address and key as typed, saved and sent to the stream if they changed. */
    private void saveRtmpFields() {
        String url = editRtmpUrl.getText().toString().trim(), key = editRtmpKey.getText().toString().trim();
        if (url.equals(rtmpUrl) && key.equals(rtmpKey)) return;
        rtmpUrl = url;
        rtmpKey = key;
        settings.putString(Settings.KEY_RTMP_URL, url);
        settings.putString(Settings.KEY_RTMP_KEY, key);
        refreshSummaries();
        if (rtmpEnabled) applyToStream();
    }

    /** rtmp:// or rtmps://, a host and a path, and a key typed or at the address's end. */
    private boolean rtmpAddressOk() {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)rtmps?://[^/\\s@]+/(\\S+?)/*").matcher(rtmpUrl);
        return m.matches() && (!rtmpKey.isEmpty() || m.group(1).contains("/"));
    }

    /** The push's state under its fields, and on its row; again each second while it's on. */
    private final Runnable rtmpTick = new Runnable() {
        @Override public void run() {
            refreshRtmpState();
            if (rtmpEnabled && isResumed && !isFinishing()) tvRtmpState.postDelayed(this, 1000);
        }
    };

    private void refreshRtmpState() {
        if (tvRtmpState == null) return;
        tvRtmpState.removeCallbacks(rtmpTick);
        String state = rtmpStateText();
        if (!state.contentEquals(tvRtmpState.getText())) tvRtmpState.setText(state);
        tvRtmpState.setVisibility(rtmpEnabled ? View.VISIBLE : View.GONE);
        if (layout != null) layout.setSummary(AdaptiveLayout.RTMP, rtmpEnabled
            ? getString(R.string.summary_pair, getString(R.string.control_on), state) : getString(R.string.control_off));
        if (rtmpEnabled && isResumed) tvRtmpState.postDelayed(rtmpTick, 1000);
    }

    String rtmpStateText() { return pushStateText(rtmpModule()); }

    /** A push's state in words (RTMP, WHIP), for its page, its row and Diagnostics. */
    String pushStateText(com.miroir.core.Push p) {
        com.miroir.core.Push.State s = p != null && isStreaming ? p.state() : com.miroir.core.Push.State.OFF;
        switch (s) {
            case LIVE: return getString(R.string.rtmp_live, getString(R.string.mbps, p.kbps() / 1000f));
            case CONNECTING: return getString(R.string.rtmp_connecting);
            case RETRYING: return getString(R.string.rtmp_retrying, p.error() != null ? p.error() : "");
            default: return getString(isStreaming && p != null && p.error() != null && "rtmp".equals(p.id())
                ? R.string.rtmp_bad_url : R.string.rtmp_with_stream);
        }
    }

    private static com.miroir.core.Push rtmpModule() {
        com.miroir.core.Module m = com.miroir.core.Modules.find("rtmp");
        return m instanceof com.miroir.core.Push ? (com.miroir.core.Push) m : null;
    }

    /** Turning off the last of Browsers, Direct links, RTSP, ONVIF, RTMP and WHIP: refused, the switch goes back on. */
    private boolean lastTarget(android.widget.CompoundButton turnedOff) {
        int on = (browsersEnabled ? 1 : 0) + (directLinksEnabled ? 1 : 0) + (rtspEnabled ? 1 : 0) + (onvifEnabled ? 1 : 0) + (rtmpEnabled ? 1 : 0)
            + (whipPage != null && whipPage.on() ? 1 : 0) + (pushPage != null ? pushPage.countOn() : 0);
        if (on > 1) return false;
        turnedOff.post(() -> turnedOff.setChecked(true));
        Toast.makeText(this, R.string.targets_one_on, Toast.LENGTH_SHORT).show();
        return true;
    }

    private void refreshNvrBlocks() {
        blockOnvif.setVisibility(onvifEnabled ? View.VISIBLE : View.GONE);
        // Motion and NVR control go through ONVIF: on its page, under it, while it's on
        findViewById(R.id.block_nvr).setVisibility(onvifEnabled ? View.VISIBLE : View.GONE);
        blockMotion.setVisibility(onvifEnabled && motionEnabled ? View.VISIBLE : View.GONE);
        refreshNvrDetails();
    }

    /** What to type into an NVR: the address, the port and the login the phone asks for. */
    private void refreshNvrDetails() {
        if (tvNvrDetails == null) return;
        String host = currentHost != null && !currentHost.isEmpty() ? currentHost : "miroir.local";
        String login = authMode == MiroirService.AuthMode.PIN ? getString(R.string.nvr_login_pin)
            : authMode == MiroirService.AuthMode.BASIC ? getString(R.string.nvr_login_password, basicUser != null ? basicUser : "")
            : getString(R.string.nvr_login_none);
        tvNvrDetails.setText(getString(R.string.nvr_add_details, host, selectedPort, login));
    }

    /** What the service saw move: the share of the picture, and where that sits on the sensitivity bar. */
    private void showMotion(boolean now, float level, float threshold) {
        if (tvMotionNow == null || !motionEnabled) return;
        tvMotionNow.setText(getString(now ? R.string.motion_now : R.string.motion_still, percent(level), percent(threshold)));
        barMotionSensitivity.setNow(MotionDetector.sensitivityToCatch(level), -1);
    }

    private static String percent(float share) {
        return String.format(Locale.getDefault(), share < .1f ? "%.1f%%" : "%.0f%%", share * 100);
    }

    /** What to give an NVR: the web port's address, as rtsp://. Plain RTSP even with HTTPS on. */
    private void refreshRtspAddress() {
        if (tvRtspAddress == null) return;
        String host = currentHost != null && !currentHost.isEmpty() ? currentHost : "miroir.local";
        refreshDirectLinks(host);
        tvRtspAddress.setText(getString(R.string.rtsp_address, "rtsp://" + host + ":" + selectedPort + "/live"));
        refreshNvrDetails();
        refreshBrowsersOff();
    }

    /** The addresses apps open, the first in full: under Direct links while it's on. */
    private void refreshDirectLinks(String host) {
        if (tvDirectLinks == null) return;
        String base = (httpsEnabled ? "https://" : "http://") + host + ":" + selectedPort;
        StringBuilder b = new StringBuilder();
        for (String path : new String[]{"/stream", "/snapshot.jpg", "/video.mp4", "/live.mp4", "/audio"}) {
            b.append(b.length() == 0 ? base + path : "\n…" + path);
        }
        for (com.miroir.core.Format f : com.miroir.core.Modules.of(com.miroir.core.Format.class)) if (f.link() != null) b.append("\n…").append(f.link());
        tvDirectLinks.setText(b);
    }

    /** Browsers off: the card says what gets the stream in place of a code nobody could open. */
    private void refreshBrowsersOff() {
        View block = findViewById(R.id.block_browsers_off);
        if (block == null || ivQrInline == null) return;
        boolean off = !browsersEnabled;
        block.setVisibility(off ? View.VISIBLE : View.GONE);
        findViewById(R.id.block_address).setVisibility(off ? View.GONE : View.VISIBLE);
        ivQrInline.setVisibility(!off && ivQrInline.getDrawable() != null ? View.VISIBLE : View.GONE);
        if (!off) return;
        List<String> to = new ArrayList<>();
        String host = currentHost != null && !currentHost.isEmpty() ? currentHost : "miroir.local";
        if (directLinksEnabled) to.add(getString(R.string.direct_links_label));
        if (rtspEnabled) to.add("rtsp://" + host + ":" + selectedPort + "/live");
        if (onvifEnabled) to.add("ONVIF");
        if (rtmpEnabled) to.add("RTMP");
        if (whipPage != null && whipPage.on()) to.add(getString(R.string.whip_label));
        if (pushPage != null) to.addAll(pushPage.namesOn());
        if (castPage != null) to.addAll(castPage.tvs());
        ((TextView) findViewById(R.id.tv_browsers_off_to)).setText(getString(R.string.browsers_off_to, android.text.TextUtils.join(", ", to)));
    }

    /** RTSP only sends H.264, so the stream is in H.264 while it's on, whatever the choice. */
    /** The picture is encoded (H.264, or H.265 when picked): a bitrate, not a JPEG quality. */
    private boolean h264Now() { return rtspEnabled || rtmpEnabled || MiroirService.CODEC_H264.equals(videoCodec) || h265Now(); }

    private boolean h265Now() { return MiroirService.CODEC_H265.equals(videoCodec) && MiroirService.codec(MiroirService.CODEC_H265) != null; }

    private Button codecButton(String codec) {
        return MiroirService.CODEC_H265.equals(codec) ? btnCodecH265 : MiroirService.CODEC_H264.equals(codec) ? btnCodecH264 : btnCodecMjpeg;
    }

    private void setupNetworks() {
        networks = NetworkGate.parseOrDefault(settings.getString(Settings.KEY_NETWORKS, NetworkGate.DEFAULT_CSV));
        internetViewers = settings.getBoolean(Settings.KEY_INTERNET_VIEWERS, false);
        refreshNetworksSummary();
        findViewById(R.id.row_networks).setOnClickListener(v -> showNetworksDialog());
        switchInternet.setChecked(internetViewers);
        switchInternet.setOnCheckedChangeListener((btn, checked) -> setInternetViewers(checked));
    }

    private void setNetworks(Set<NetworkGate.Kind> chosen) {
        if (chosen.isEmpty()) return;
        networks = EnumSet.copyOf(chosen);
        settings.putString(Settings.KEY_NETWORKS, NetworkGate.toCsv(networks));
        refreshNetworksSummary();
        applyToStream();
    }

    private void setInternetViewers(boolean on) {
        internetViewers = on;
        settings.putBoolean(Settings.KEY_INTERNET_VIEWERS, on);
        if (switchInternet.isChecked() != on) switchInternet.setChecked(on);
        refreshSummaries();
        applyToStream();
    }

    private void refreshNetworksSummary() {
        List<String> names = new ArrayList<>();
        for (NetworkGate.Kind k : NetworkGate.Kind.values()) {
            if (networks.contains(k)) names.add(k == NetworkGate.Kind.OTHER ? getString(R.string.networks_other_short) : kindLabel(k));
        }
        tvNetworksSummary.setText(android.text.TextUtils.join(", ", names));
    }

    /** A box for each kind of network; Done stays off with none ticked, as then nobody could watch. */
    private void showNetworksDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_networks, null);
        Dialog dialog = showCardDialog(view);
        int[] ids = {R.id.check_net_wifi, R.id.check_net_ethernet, R.id.check_net_hotspot, R.id.check_net_vpn,
            R.id.check_net_mobile, R.id.check_net_other};
        NetworkGate.Kind[] kinds = NetworkGate.Kind.values();
        android.widget.CheckBox[] boxes = new android.widget.CheckBox[ids.length];
        Button done = view.findViewById(R.id.btn_networks_done);
        TextView none = view.findViewById(R.id.tv_networks_none);
        Runnable check = () -> {
            boolean any = false;
            for (android.widget.CheckBox b : boxes) any |= b.isChecked();
            done.setEnabled(any);
            done.setAlpha(any ? 1f : 0.4f);
            none.setVisibility(any ? View.GONE : View.VISIBLE);
        };
        int[] hints = {0, R.string.networks_hint_ethernet, R.string.networks_hint_hotspot, R.string.networks_hint_vpn,
            R.string.networks_hint_mobile, R.string.networks_hint_other};
        for (int i = 0; i < ids.length; i++) {
            boxes[i] = view.findViewById(ids[i]);
            if (hints[i] != 0) {
                // The name, and under it in small muted type what it covers
                String name = boxes[i].getText().toString();
                android.text.SpannableString text = new android.text.SpannableString(name + "\n" + getString(hints[i]));
                text.setSpan(new android.text.style.RelativeSizeSpan(0.85f), name.length(), text.length(), 0);
                text.setSpan(new android.text.style.ForegroundColorSpan(themeColor(R.attr.appTextMuted)), name.length(), text.length(), 0);
                boxes[i].setText(text);
            }
            boxes[i].setChecked(networks.contains(kinds[i]));
            boxes[i].setOnCheckedChangeListener((b, c) -> check.run());
        }
        check.run();
        view.findViewById(R.id.btn_networks_cancel).setOnClickListener(c -> dialog.dismiss());
        done.setOnClickListener(c -> {
            Set<NetworkGate.Kind> chosen = EnumSet.noneOf(NetworkGate.Kind.class);
            for (int i = 0; i < ids.length; i++) if (boxes[i].isChecked()) chosen.add(kinds[i]);
            setNetworks(chosen);
            dialog.dismiss();
        });
    }

    private void setupMdns() {
        mdnsEnabled = !Light.ON && settings.getBoolean(Settings.KEY_MDNS, true);
        switchMdns.setChecked(mdnsEnabled);
        switchMdns.setOnCheckedChangeListener((btn, checked) -> {
            mdnsEnabled = checked;
            settings.putBoolean(Settings.KEY_MDNS, checked);
            applyToStream();
        });
        // Off unless asked: the phone's battery, heat and Wi-Fi aren't needed to watch
        shareDiagnostics = settings.getBoolean(Settings.KEY_SHARE_DIAGNOSTICS, false);
        switchShareDiagnostics.setChecked(shareDiagnostics);
        switchShareDiagnostics.setOnCheckedChangeListener((btn, checked) -> {
            shareDiagnostics = checked;
            settings.putBoolean(Settings.KEY_SHARE_DIAGNOSTICS, checked);
            applyToStream();
        });
        // Off unless asked: any app can send com.miroir.SET
        switchAdbProtection.setChecked(settings.getBoolean(Settings.KEY_ADB_PROTECTION, false));
        switchAdbProtection.setOnCheckedChangeListener((btn, checked) -> settings.putBoolean(Settings.KEY_ADB_PROTECTION, checked));
    }

    private void setupIps() {
        // Listed on open, since interfaces change while the app runs
        btnIpDropdown.setOnClickListener(v -> {
            Map<String, String> kinds = getLocalIpKinds();
            List<String> ips = new ArrayList<>(kinds.keySet());
            // With an imported certificate, its host names give a warning-free URL
            for (String n : Light.ON ? new ArrayList<String>() : certHostNames()) {
                if (!ips.contains(n)) ips.add(0, n);
                kinds.put(n, getString(R.string.ip_kind_cert));
            }
            // Claimed a moment after the stream starts, and may be miroir-2.local if the name was taken
            String local = MiroirService.mdnsModule() == null ? null : MiroirService.mdnsModule().claimedHost();
            if (local != null && !ips.contains(local)) {
                ips.add(local);
                kinds.put(local, getString(R.string.ip_kind_mdns));
            }
            if (ips.isEmpty()) {
                Toast.makeText(this, R.string.no_address, Toast.LENGTH_SHORT).show();
                return;
            }
            View view = getLayoutInflater().inflate(R.layout.dialog_ip, null);
            Dialog dialog = showCardDialog(view);
            LinearLayout list = view.findViewById(R.id.list_ips);
            // Mobile data addresses rarely reach a viewer, so they stay folded away
            LinearLayout mobileList = view.findViewById(R.id.list_ips_mobile);
            LinearLayout restList = view.findViewById(R.id.list_ips_rest);
            TextView mobileToggle = view.findViewById(R.id.btn_ip_mobile);
            String mobileKind = getString(R.string.ip_kind_mobile);
            int mobileCount = 0;
            for (String ip : ips) if (mobileKind.equals(kinds.get(ip))) mobileCount++;
            if (mobileCount > 0) {
                String label = mobileKind + " (" + mobileCount + ")";
                mobileToggle.setText("\u25B8  " + label);
                mobileToggle.setVisibility(View.VISIBLE);
                mobileToggle.setOnClickListener(t -> {
                    boolean open = mobileList.getVisibility() != View.VISIBLE;
                    mobileList.setVisibility(open ? View.VISIBLE : View.GONE);
                    mobileToggle.setText((open ? "\u25BE  " : "\u25B8  ") + label);
                });
            }
            // Anything listed after mobile data goes below its fold
            boolean pastMobile = false;
            for (String ip : ips) {
                boolean isMobile = mobileKind.equals(kinds.get(ip));
                if (isMobile) pastMobile = true;
                LinearLayout parent = isMobile ? mobileList : pastMobile ? restList : list;
                String url = buildUrl(ip);
                boolean current = url.equals(currentUrl);
                View row = getLayoutInflater().inflate(R.layout.item_ip, parent, false);
                boolean off = !reachable(ip);
                ((TextView) row.findViewById(R.id.tv_ip_kind)).setText(off
                    ? getString(R.string.ip_kind_network_off, kinds.get(ip)) : kinds.get(ip));
                ((TextView) row.findViewById(R.id.tv_ip_url)).setText(url);
                if (off) {
                    // Nobody gets in through it: shown so the phone's addresses all make sense, not to pick
                    row.setAlpha(0.45f);
                    parent.addView(row);
                    continue;
                }
                if (current) {
                    ((CardView) row).setCardBackgroundColor(themeColor(R.attr.appSurfaceAlt));
                    row.findViewById(R.id.iv_ip_check).setVisibility(View.VISIBLE);
                }
                row.findViewById(R.id.row_ip).setOnClickListener(r -> {
                    updateUrlDisplay(ip);
                    dialog.dismiss();
                });
                parent.addView(row);
            }
            view.findViewById(R.id.btn_ip_close).setOnClickListener(c -> dialog.dismiss());
        });
    }

    /** Theme and bars, before a screen of Miroir's is created. */
    static void prepareWindow(androidx.activity.ComponentActivity a, Settings settings) {
        boolean light = applyTheme(a, settings);
        // Light themes want dark bar icons; the nav bar can't have them before Android 8, so it gets a scrim
        EdgeToEdge.enable(a,
            light ? SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT) : SystemBarStyle.dark(Color.TRANSPARENT),
            light ? SystemBarStyle.light(Color.TRANSPARENT, 0x801b1b1b)        : SystemBarStyle.dark(Color.TRANSPARENT));
    }

    static void padForBars(Activity a) {
        // Shows behind the bars, which stay black on older Android otherwise
        a.findViewById(android.R.id.content).setBackgroundColor(themeColor(a, R.attr.appBackground));
        ViewCompat.setOnApplyWindowInsetsListener(a.findViewById(android.R.id.content), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    /** Sets the saved theme before any view inflates; returns true when it's a light one. */
    private static boolean applyTheme(Activity a, Settings settings) {
        String theme = settings.getString(Settings.KEY_THEME, "system");
        boolean night = (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        // Wallpaper colors only exist from Android 12, earlier ones fall back to following the system
        if (theme.equals("you") && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) theme = "system";
        if (!Arrays.asList(THEME_KEYS).subList(0, themeCount()).contains(theme)) theme = "system";
        // A TV is watched in a dim room and seldom says it's in night mode
        if (theme.equals("system")) theme = night || AdaptiveLayout.isTv(a) ? "dark" : "light";
        switch (theme) {
            case "you":
                a.setTheme(night ? R.style.Theme_Miroir_You : R.style.Theme_Miroir_You_Light);
                return !night;
            case "light":    a.setTheme(R.style.Theme_Miroir_Light);        return true;
            case "black":    a.setTheme(R.style.Theme_Miroir_Black);        return false;
            case "contrast": a.setTheme(R.style.Theme_Miroir_HighContrast); return false;
            default:         a.setTheme(R.style.Theme_Miroir);              return false;
        }
    }

    private void setupThemePicker() {
        findViewById(R.id.header_theme).setOnClickListener(this::showThemeMenu);
        btnTheme.setOnClickListener(this::showThemeMenu);
    }

    private void showThemeMenu(View v) {
        {
            String current = settings.getString(Settings.KEY_THEME, "system");
            PopupMenu popup = new PopupMenu(this, v);
            int count = themeCount();
            for (int i = 0; i < count; i++) {
                popup.getMenu().add(0, i, i, getString(THEME_LABELS[i])).setChecked(THEME_KEYS[i].equals(current));
            }
            popup.getMenu().setGroupCheckable(0, true, true);
            popup.setOnMenuItemClickListener(item -> {
                String picked = THEME_KEYS[item.getItemId()];
                if (!picked.equals(current)) {
                    settings.putString(Settings.KEY_THEME, picked);
                    recreate();
                }
                return true;
            });
            popup.show();
        }
    }

    private int themeColor(int attr) { return themeColor(this, attr); }

    static int themeColor(Context c, int attr) {
        TypedValue tv = new TypedValue();
        c.getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    static boolean isVirtualInterface(String name) { return NetworkGate.isVirtual(name); }

    /** Tunnels a viewer on the same VPN can reach the phone through, like WireGuard's tun0. */
    static boolean isVpnInterface(String name) { return NetworkGate.isVpn(name); }

    /** The network each address listed by getLocalIpKinds is on. */
    private final Map<String, NetworkGate.Kind> ipNetworks = new java.util.concurrent.ConcurrentHashMap<>();

    /** Whether viewers can reach {@code host}: names (miroir.local, the certificate's) are on every network allowed. */
    private boolean reachable(String host) {
        NetworkGate.Kind k = ipNetworks.get(host);
        return k == null || networks.contains(k);
    }

    String kindLabel(NetworkGate.Kind k) {
        switch (k) {
            case WIFI:     return getString(R.string.ip_kind_wifi);
            case ETHERNET: return getString(R.string.ip_kind_ethernet);
            case HOTSPOT:  return getString(R.string.ip_kind_hotspot);
            case VPN:      return getString(R.string.ip_kind_vpn);
            case MOBILE:   return getString(R.string.ip_kind_mobile);
            default:       return getString(R.string.networks_other);
        }
    }

    /** IPv4 addresses of all usable interfaces: VPN, Ethernet, Wi-Fi, mobile data, then the rest. */
    private List<String> getAllLocalIps() {
        return new ArrayList<>(getLocalIpKinds().keySet());
    }

    /** Same addresses and order as getAllLocalIps, each with a label for the kind of network. */
    private Map<String, String> getLocalIpKinds() {
        Map<String, String> vpn = new LinkedHashMap<>(), wired = new LinkedHashMap<>(), wifi = new LinkedHashMap<>(),
            other = new LinkedHashMap<>(), mobile = new LinkedHashMap<>();
        ipNetworks.clear();
        try {
            for (NetworkInterface iface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                String name = iface.getName().toLowerCase(Locale.ROOT);
                NetworkGate.Kind k = NetworkGate.kindOf(name);
                boolean tunnel = k == NetworkGate.Kind.VPN;
                if (!tunnel && isVirtualInterface(name)) continue;
                Map<String, String> bucket = tunnel ? vpn
                    : k == NetworkGate.Kind.ETHERNET ? wired
                    : k == NetworkGate.Kind.WIFI ? wifi
                    : k == NetworkGate.Kind.MOBILE ? mobile : other;
                String kind = k == NetworkGate.Kind.OTHER ? getString(R.string.ip_kind_other, name) : kindLabel(k);
                for (InetAddress addr : Collections.list(iface.getInetAddresses())) {
                    String host = addr.getHostAddress();
                    if (addr.isLoopbackAddress() || host == null || host.contains(":")) continue;
                    bucket.put(host, kind);
                    ipNetworks.put(host, k);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "IP error", e);
        }
        Map<String, String> ips = new LinkedHashMap<>(vpn);
        for (Map.Entry<String, String> e : wired.entrySet()) if (!ips.containsKey(e.getKey())) ips.put(e.getKey(), e.getValue());
        for (Map.Entry<String, String> e : wifi.entrySet()) if (!ips.containsKey(e.getKey())) ips.put(e.getKey(), e.getValue());
        for (Map.Entry<String, String> e : mobile.entrySet()) if (!ips.containsKey(e.getKey())) ips.put(e.getKey(), e.getValue());
        for (Map.Entry<String, String> e : other.entrySet()) if (!ips.containsKey(e.getKey())) ips.put(e.getKey(), e.getValue());
        return ips;
    }

    private String getLocalIpAddress() {
        List<String> ips = getAllLocalIps();
        // The QR code and the address shown are on a network that can watch, if there's one
        for (String ip : ips) if (reachable(ip)) return ip;
        return ips.isEmpty() ? "0.0.0.0" : ips.get(0);
    }

    private String buildUrl(String ip) {
        String url = (httpsEnabled ? "https://" : "http://") + ip + ":" + selectedPort;
        if (authMode == MiroirService.AuthMode.PIN) url += "/?pin=" + currentPin;
        return url;
    }

    private void updateUrlDisplay(String ip) {
        currentHost = ip;
        refreshRtspAddress();
        currentUrl = buildUrl(ip);
        // Asked for by the QR code shortcut before the stream was up
        if (qrWhenUp && isStreaming) { qrWhenUp = false; tvUrl.post(this::showQrCode); }
        // The scheme small above, the host big and the port dimmed below: one line at any width
        String port = ":" + selectedPort;
        android.text.SpannableString host = new android.text.SpannableString(ip + port);
        host.setSpan(new android.text.style.ForegroundColorSpan(tvUrlScheme.getCurrentTextColor()),
            ip.length(), host.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        tvUrlScheme.setText(httpsEnabled ? "https" : "http");
        tvUrl.setText(host);
        tvUrl.setContentDescription((httpsEnabled ? "https://" : "http://") + ip + port);
        fitUrl();
        // With a VPN up, Android only accepts this app's traffic through the tunnel,
        // unless the viewer comes in through that tunnel too
        boolean blocked = isVpnActive() && !getString(R.string.ip_kind_vpn).equals(getLocalIpKinds().get(ip));
        tvUrlHint.setText(R.string.vpn_warning);
        tvUrlHint.setVisibility(blocked ? View.VISIBLE : View.GONE);
        boolean pin = authMode == MiroirService.AuthMode.PIN, basic = authMode == MiroirService.AuthMode.BASIC;
        blockPin.setVisibility(pin || basic ? View.VISIBLE : View.GONE);
        tvPinThen.setText(pin ? R.string.pin_then : R.string.login_then);
        tvPinBig.setText(pin && currentPin.length() == 6 ? currentPin.substring(0, 3) + " " + currentPin.substring(3) : basicUser);
        tvPinBig.setContentDescription(pin ? currentPin.replace("", " ").trim() : basicUser);
        refreshUrlViews();
    }

    /** The address at its biggest size that fits one line, down to 13 sp; IPv6 and long names shrink. */
    private void fitUrl() {
        View box = (View) tvUrl.getParent();
        int room = box.getWidth() - box.getPaddingLeft() - box.getPaddingRight() - tvUrl.getPaddingLeft() - tvUrl.getPaddingRight();
        if (room <= 0) return;
        float sp = tvUrl.getTag() instanceof Float ? (Float) tvUrl.getTag() : 22f;
        android.text.TextPaint paint = new android.text.TextPaint(tvUrl.getPaint());
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        String text = tvUrl.getText().toString();
        while (sp > 13f) {
            paint.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp, dm));
            if (paint.measureText(text) <= room) break;
            sp -= 0.5f;
        }
        // Same size: no new layout, so this can't loop
        if (Math.abs(tvUrl.getTextSize() - android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp, dm)) > 0.5f) tvUrl.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp);
    }

    /** The code to scan, always on screen while streaming; tapping it shows it bigger. */
    private void refreshUrlViews() {
        String shown = (String) ivQrInline.getTag();
        if (currentUrl.equals(shown)) return;
        Bitmap qr = currentUrl.isEmpty() ? null : qrBitmap(currentUrl);
        ivQrInline.setImageBitmap(qr);
        ivQrInline.setTag(currentUrl);
        ivQrInline.setVisibility(qr != null ? View.VISIBLE : View.GONE);
        refreshBrowsersOff();
    }

    private void copyUrl() {
        if (currentUrl.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.stream_url), currentUrl));
        // Android 13 and newer show their own note of it
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
    }

    private void refreshViewers() {
        tvViewers.setText(viewersTitle(MiroirService.viewers()));
        tvViewers.setVisibility(View.VISIBLE);
        refreshAutoNow();
        if (viewersDialog != null) showViewerList();
    }

    /** Such as "2 people watching". The service's own words are lowercase, for the notification. */
    private String viewersTitle(int count) {
        String viewers = MiroirService.viewerText(getResources(), count);
        return viewers.substring(0, 1).toUpperCase(androidx.core.os.ConfigurationCompat.getLocales(getResources().getConfiguration()).get(0))
            + viewers.substring(1);
    }

    private AlertDialog viewersDialog;
    private TextView viewersText;
    /** Keeps the times in the open list going. */
    private final Runnable viewersTick = new Runnable() {
        @Override public void run() {
            if (viewersDialog == null) return;
            showViewerList();
            tvViewers.postDelayed(this, 1000);
        }
    };

    /** Who is watching: what with, from where, in which format and for how long. */
    private void openViewers() {
        if (Light.ON) return;
        float dp = getResources().getDisplayMetrics().density;
        viewersText = new TextView(this);
        viewersText.setTextColor(themeColor(R.attr.appText));
        viewersText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        viewersText.setLineSpacing(0, 1.15f);
        viewersText.setPadding(Math.round(24 * dp), Math.round(8 * dp), Math.round(24 * dp), Math.round(8 * dp));
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(viewersText);
        viewersDialog = new AlertDialog.Builder(this)
            .setTitle(viewersTitle(Viewers.list().size()))
            .setView(scroll)
            .setPositiveButton(android.R.string.ok, null)
            .create();
        viewersDialog.setOnDismissListener(d -> {
            viewersDialog = null;
            tvViewers.removeCallbacks(viewersTick);
        });
        viewersDialog.show();
        viewersTick.run();
    }

    private void showViewerList() {
        java.util.List<Viewers.Entry> list = Viewers.list();
        viewersDialog.setTitle(viewersTitle(list.size()));
        if (list.isEmpty()) {
            setIfChanged(viewersText, getString(R.string.viewers_none));
            return;
        }
        String controller = MiroirService.controllerNow();
        android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder();
        for (Viewers.Entry e : list) {
            if (text.length() > 0) text.append("\n\n");
            int start = text.length();
            text.append(e.device);
            text.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, text.length(), 0);
            String where = e.via != null ? getString(R.string.viewer_via, e.address, e.via) : e.address;
            text.append('\n').append(getString(R.string.summary_pair, getString(R.string.summary_pair, where, e.format),
                android.text.format.DateUtils.formatElapsedTime(e.seconds())));
            if (e.address.equals(controller)) text.append('\n').append(getString(R.string.viewer_has_control));
        }
        if (!text.toString().contentEquals(viewersText.getText())) viewersText.setText(text);
    }

    private boolean isVpnActive() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Exception e) {
            return false;
        }
    }

    /** The QR code of {@code url}, or null if it can't be made. */
    private static Bitmap qrBitmap(String url) {
        try {
            // One pixel per module with a 2 module quiet zone, then scaled up by a whole number so edges stay sharp
            BitMatrix matrix = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0,
                Collections.singletonMap(EncodeHintType.MARGIN, 2));
            int width = matrix.getWidth(), height = matrix.getHeight();
            int[] pixels = new int[width * height];
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    pixels[y * width + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap small = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
            int scale = Math.max(1, 720 / width);
            return Bitmap.createScaledBitmap(small, width * scale, height * scale, false);
        } catch (Exception e) {
            Log.e(TAG, "QR code generation failed", e);
            return null;
        }
    }

    private void showQrCode() {
        if (currentUrl == null || currentUrl.isEmpty()) return;
        Bitmap bitmap = qrBitmap(currentUrl);
        if (bitmap == null) {
            Toast.makeText(this, R.string.qr_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        View view = getLayoutInflater().inflate(R.layout.dialog_qr, null);
        ImageView imageView = view.findViewById(R.id.iv_qr);
        imageView.setImageBitmap(bitmap);
        TextView url = view.findViewById(R.id.tv_qr_url);
        url.setText(currentUrl);
        url.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.stream_url), currentUrl));
            Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
        });

        Dialog dialog = showCardDialog(view);
        view.findViewById(R.id.btn_qr_close).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btn_qr_share).setOnClickListener(v -> shareQrCode(bitmap));
    }

    /** Shows a rounded card layout as a dialog, phone-width even on tablets. */
    private Dialog showCardDialog(View view) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(view);
        Window window = dialog.getWindow();
        if (window != null) {
            // Let the card's rounded corners show
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            float density = getResources().getDisplayMetrics().density;
            int screen = getResources().getDisplayMetrics().widthPixels;
            window.setLayout(Math.min(screen - Math.round(32 * density), Math.round(380 * density)),
                WindowManager.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        return dialog;
    }

    private void shareQrCode(Bitmap bitmap) {
        try {
            // Fixed name, so shares overwrite one file
            File file = new File(getCacheDir(), "miroir_qr.png");
            try (FileOutputStream fos = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent shareIntent = new Intent(Intent.ACTION_SEND)
                .setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(shareIntent, getString(R.string.qr_share_title)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.qr_share_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void setupResolution() {
        maxWidthPref  = settings.getInt(Settings.KEY_MAX_WIDTH, 1280);
        maxHeightPref = settings.getInt(Settings.KEY_MAX_HEIGHT, 720);
        exactSize     = settings.getBoolean(Settings.KEY_EXACT_SIZE, false);
        sizePx        = settings.getBoolean(Settings.KEY_SIZE_PX, false);
        sizePercent   = settings.getInt(Settings.KEY_SIZE_PERCENT, 100);
        btnUnitPercent.setOnClickListener(v -> setUnit(false));
        btnUnitPx.setOnClickListener(v -> setUnit(true));
        barSize.setListener(v -> {
            if (!sizePx) { setPercent(v); return; }
            for (int[] size : RESOLUTIONS) if (size[1] == v) setSize(size[0], size[1], false);
        });
        valueSize.setOnClickListener(v -> {
            if (sizePx) askNumbers(getString(R.string.unit_px_name), new int[]{maxWidthPref, maxHeightPref}, MIN_SIZE, MAX_SIZE,
                getString(R.string.resolution_invalid, MIN_SIZE, MAX_SIZE), n -> setSize(n[0], n[1], true));
            else askNumbers(getString(R.string.unit_percent_name), new int[]{sizePercent}, 10, 100,
                getString(R.string.value_range, getString(R.string.percent, 10), getString(R.string.percent, 100)),
                n -> setPercent(n[0]));
        });
        refreshSizeViews();
    }

    /** {@code exact} streams that very size; otherwise the phone's own shape is fitted within it. */
    private void setSize(int w, int h, boolean exact) {
        // Encoders only take even sizes
        maxWidthPref  = w & ~1;
        maxHeightPref = h & ~1;
        exactSize     = exact;
        settings.putInt(Settings.KEY_MAX_WIDTH, maxWidthPref);
        settings.putInt(Settings.KEY_MAX_HEIGHT, maxHeightPref);
        settings.putBoolean(Settings.KEY_EXACT_SIZE, exactSize);
        sizeChanged();
    }

    private void setPercent(int percent) {
        sizePercent = percent;
        settings.putInt(Settings.KEY_SIZE_PERCENT, percent);
        sizeChanged();
    }

    /** Pixels, or a share of the screen. Each keeps its own choice. */
    private void setUnit(boolean px) {
        if (px == sizePx) return;
        sizePx = px;
        settings.putBoolean(Settings.KEY_SIZE_PX, px);
        sizeChanged();
    }

    private void sizeChanged() {
        refreshSizeViews();
        applyToStream();
        refreshPictureViews();
        refreshSummaries();
    }

    /** The phone's screen as it is now, turned and folded the way it is. */
    private int[] screenSize() {
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(m);
        return new int[]{m.widthPixels, m.heightPixels};
    }

    /** What the stream would be right now, in pixels. */
    private int[] streamSize() { return streamSize(sizePercent); }

    private int[] streamSize(int percent) {
        int[] screen = screenSize();
        // The part the chain's crops leave is sized as the whole screen would be
        Crop crop = videoPage != null ? Crop.chain(videoPage.composer().fromSource()) : Crop.NONE;
        screen = new int[]{crop.width(screen[0]), crop.height(screen[1])};
        if (!sizePx) return MiroirService.scaled(screen[0], screen[1], percent);
        if (exactSize) return new int[]{maxWidthPref, maxHeightPref};
        return MiroirService.computeCapSize(screen[0], screen[1], maxWidthPref, maxHeightPref);
    }

    /** The share of the screen sent now: auto quality's, fitting the viewers, or the setting. */
    private int percentSent() {
        int live = autoQuality && isStreaming ? MiroirService.autoPercentNow() : -1;
        return live >= 0 ? Math.min(sizePercent, live) : sizePercent;
    }

    /** Such as "75%", "720p" or "1000 × 800". */
    private String sizeName() {
        if (!sizePx) return getString(R.string.percent, sizePercent);
        return exactSize ? getString(R.string.size_value, maxWidthPref, maxHeightPref) : getString(R.string.height_p, maxHeightPref);
    }

    private void refreshSizeViews() {
        if (barSize == null) return;
        highlight(btnUnitPercent, !sizePx);
        highlight(btnUnitPx, sizePx);
        int[] stops = new int[RESOLUTIONS.length];
        String[] labels = new String[stops.length];
        for (int i = 0; i < stops.length; i++) {
            stops[i] = sizePx ? RESOLUTIONS[i][1] : PERCENTS[i];
            labels[i] = getString(sizePx ? R.string.height_p : R.string.percent, stops[i]);
        }
        barSize.setStops(stops, labels);
        // A typed size sits by its short side, as 720p does
        barSize.setValue(sizePx ? Math.min(maxWidthPref, maxHeightPref) : sizePercent);
        if (!sizePx) {
            int[] now = streamSize(percentSent());
            tvSizeHint.setText(getString(R.string.size_follows, getString(R.string.size_value, now[0], now[1])));
        } else {
            tvSizeHint.setText(R.string.resolution_custom_hint);
        }
        tvSizeHint.setVisibility(!sizePx || exactSize ? View.VISIBLE : View.GONE);
        // Pixels lock the size for auto quality
        refreshLocks();
        refreshPictureViews();
    }

    /** What's typed in a number field, or -1. */
    private static int number(EditText field) {
        try {
            return Integer.parseInt(field.getText().toString().trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private String join(String a, String b) { return a == null ? b : getString(R.string.summary_pair, a, b); }

    private static final String[] VIDEO_CODECS = {MiroirService.CODEC_MJPEG, MiroirService.CODEC_H264, MiroirService.CODEC_H265};

    private void setupCodecs() {
        videoCodec = settings.getString(Settings.KEY_VIDEO_CODEC, MiroirService.CODEC_MJPEG);
        for (int i = 0; i < VIDEO_CODECS.length; i++) {
            String codec = VIDEO_CODECS[i];
            codecButton(codec).setOnClickListener(v -> {
                if (codec.equals(videoCodec)) return;
                videoCodec = codec;
                settings.putString(Settings.KEY_VIDEO_CODEC, codec);
                refreshLocks();
                applyToStream();
                refreshCodecViews();
            });
        }
        com.miroir.core.VideoCodec vc = MiroirService.codec(MiroirService.CODEC_H264);
        String profile = vc != null ? vc.parseProfile(settings.getString(Settings.KEY_H264_PROFILE, com.miroir.core.VideoCodec.AUTO)) : null;
        h264Profile = profile != null ? profile : com.miroir.core.VideoCodec.AUTO;
        for (int i = 0; i < btnProfiles.length; i++) {
            String p = com.miroir.core.VideoCodec.PROFILES[i];
            btnProfiles[i].setOnClickListener(v -> setH264Profile(p));
        }
        refreshCodecViews();
    }

    private void setH264Profile(String p) {
        if (p.equals(h264Profile)) return;
        h264Profile = p;
        settings.putString(Settings.KEY_H264_PROFILE, p);
        applyToStream();
        refreshCodecViews();
    }

    /** The profile row: what the encoder offers, and while streaming what it makes. */
    private void refreshProfileViews(boolean h264) {
        if (blockProfile == null) return;
        blockProfile.setVisibility(h264 ? View.VISIBLE : View.GONE);
        if (!h264) return;
        com.miroir.core.VideoCodec vc = MiroirService.codec(MiroirService.CODEC_H264);
        StringBuilder missing = new StringBuilder();
        for (int i = 0; i < btnProfiles.length; i++) {
            String p = com.miroir.core.VideoCodec.PROFILES[i];
            boolean offered = vc != null && vc.offers(p);
            highlight(btnProfiles[i], p.equals(h264Profile));
            btnProfiles[i].setEnabled(offered);
            // highlight() sets the colors, which hides the disabled look
            btnProfiles[i].setAlpha(offered ? 1f : 0.38f);
            if (!offered) missing.append(missing.length() > 0 ? ", " : "").append(btnProfiles[i].getText());
        }
        String hint = getString(R.string.profile_hint);
        if (missing.length() > 0) hint += "\n" + getString(R.string.profile_missing, missing);
        String now = isStreaming ? MiroirService.h264ProfileNow() : null;
        if (now != null) hint += "\n" + getString(R.string.profile_now, profileName(now));
        setIfChanged(tvProfileHint, hint);
    }

    private String profileName(String p) {
        for (int i = 0; i < btnProfiles.length; i++) if (com.miroir.core.VideoCodec.PROFILES[i].equals(p)) return btnProfiles[i].getText().toString();
        return p;
    }

    /** H.264 turns the quality slider into a bitrate; Opus fixes the sample rate and encoding. */
    void refreshCodecViews() {
        boolean h264 = h264Now();
        // Only with the H.265 plugin, on a phone whose encoder has it
        btnCodecH265.setVisibility(MiroirService.codec(MiroirService.CODEC_H265) != null ? View.VISIBLE : View.GONE);
        boolean h265 = h265Now();
        tvVideoCodecHint.setText(h265 ? R.string.video_codec_hint_h265 : rtspEnabled ? R.string.video_codec_hint_rtsp
            : rtmpEnabled ? R.string.video_codec_hint_rtmp : h264 ? R.string.video_codec_hint_h264 : R.string.video_codec_hint_mjpeg);
        highlight(btnCodecMjpeg, !h264);
        highlight(btnCodecH264, h264 && !h265);
        highlight(btnCodecH265, h265);
        btnCodecMjpeg.setEnabled(!rtspEnabled && !rtmpEnabled);
        // The profiles are H.264's
        refreshProfileViews(h264 && !h265);
        refreshAvViews();
        refreshPictureViews();
        refreshSummaries();
    }

    /** Quality in percent, or with H.264 the bitrate it gives at this size and frame rate. */
    private String qualityName(int quality) {
        if (!h264Now()) return getString(R.string.percent, quality);
        int[] size = streamSize();
        return getString(R.string.mbps, MiroirService.h264Bitrate(size[0], size[1], fpsNow(), quality) / 1_000_000f);
    }

    /** The values on the bars, and with auto quality, what it uses now. */
    private void refreshPictureViews() {
        if (barQuality == null || barSize == null || barFps == null) return;
        boolean h264 = h264Now();
        tvQualityLabel.setText(h264 ? (autoQuality ? R.string.highest_bitrate_label : R.string.bitrate_label)
            : (autoQuality ? R.string.highest_quality_label : R.string.quality_label));
        String[] labels = new String[QUALITY_STOPS.length];
        java.util.Arrays.fill(labels, "");
        labels[0] = qualityName(QUALITY_STOPS[0]);
        // A bitrate is less even than a percentage: only the ends, which can't repeat
        if (!h264) labels[4] = qualityName(QUALITY_STOPS[4]);
        labels[labels.length - 1] = qualityName(QUALITY_STOPS[labels.length - 1]);
        barQuality.setStops(QUALITY_STOPS, labels);
        barQuality.setValue(selectedQuality);
        barFps.setValue(fpsNow());
        setIfChanged(valueQuality, qualityName(selectedQuality));
        setIfChanged(valueSize, sizeName());
        setIfChanged(valueFps, fpsText());
        if (tvFpsHint != null) {
            tvFpsHint.setVisibility(frameMs > 0 ? View.VISIBLE : View.GONE);
            if (frameMs > 0) setIfChanged(tvFpsHint, getString(h264 ? R.string.frame_every_h264 : R.string.frame_every,
                FrameRate.seconds(frameMs, Locale.getDefault())));
        }
        refreshAutoNow();
    }

    /**
     * One value's chip and bar: locked, as set, or lowered to {@code now} by auto quality, which
     * goes no lower than {@code floor}. -1 for now when auto isn't adjusting it.
     */
    private void showNow(TextView chip, ValueBar bar, TextView value, String name, int bit, int set, int now, int floor, String nowName) {
        boolean locked = ((autoLocks | forcedLocks()) & bit) != 0, lowered = !locked && now >= 0 && now < set;
        String state = !autoQuality ? null : locked ? getString(R.string.value_locked)
            : lowered ? getString(R.string.value_now, nowName) : getString(R.string.value_as_set);
        if (state == null) {
            chip.setVisibility(View.GONE);
            bar.setNow(-1, -1);
        } else {
            setIfChanged(chip, state);
            chip.setTextColor(themeColor(lowered ? R.attr.appPrimary : R.attr.appTextMuted));
            chip.setVisibility(View.VISIBLE);
            bar.setNow(locked ? -1 : lowered ? now : set, locked ? -1 : Math.min(floor, set));
        }
        String said = state == null ? value.getText().toString() : getString(R.string.summary_pair, value.getText(), state);
        bar.setContentDescription(name);
        ViewCompat.setStateDescription(bar, said);
        value.setContentDescription(getString(R.string.summary_pair, name, said));
        ViewCompat.replaceAccessibilityAction(value, androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
            getString(R.string.value_type), null);
    }

    private void setupPort() {
        selectedPort = settings.getInt(Settings.KEY_PORT, DEFAULT_PORT);
        editPort.setText(String.valueOf(selectedPort));
        editPort.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) validateAndApplyPort();
        });
        applyOnDone(editPort);
    }

    /** Each chain's source as the Picture and Sound settings pick it, on its row. */
    private void refreshSourceNames() {
        if (videoPage == null || audioPage == null) return;
        // None: the chain's steps are kept, and wait for a source
        videoPage.composer().sourceName(getString(soundOnly ? R.string.no_picture
            : cameraSource != null && cameraSource.mode() == Compositor.INSTEAD ? R.string.source_camera : R.string.source_screen));
        if (soundPage != null) audioPage.composer().sourceName(getString(!audioEnabled ? R.string.no_sound : SoundEnds.name(soundSource())));
        videoPage.refresh();
        audioPage.refresh();
    }

    /** The two composers' pages; each shows only when the build has a kind of mod for it. */
    private void setupComposers() {
        ComposerPage.Host changed = () -> {
            applyToStream();
            refreshSummaries();
            if (cameraSource != null) cameraSource.refresh();
        };
        ComposerPage.Host videoChanged = () -> {
            // A bubble needs the camera: asked for once one is on
            if (cameraSource != null && videoPage.composer().on("bubble") && ActivityCompat.checkSelfPermission(this,
                    android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                cameraAnswer = granted -> {
                    if (!granted) android.widget.Toast.makeText(this, R.string.camera_denied, android.widget.Toast.LENGTH_LONG).show();
                    changed.changed();
                };
                cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA);
            }
            changed.changed();
            // A crop changes the stream's size
            refreshSizeViews();
        };
        videoPage = new ComposerPage<>(this, settings, Settings.KEY_VIDEO_MODS, com.miroir.core.Composer.video(),
            R.id.list_video_mods, R.id.btn_add_video_mod, videoChanged);
        audioPage = new ComposerPage<>(this, settings, Settings.KEY_AUDIO_MODS, com.miroir.core.Composer.audio(),
            R.id.list_audio_mods, R.id.btn_add_audio_mod, changed);
        refreshSourceNames();
        // Most TVs, and some phones, have no camera to put in a bubble
        if (MiroirService.cameraModule() == null
                || !getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)) videoPage.hide("bubble");
        // Two Add buttons: each says which composer it adds to
        findViewById(R.id.btn_add_video_mod).setContentDescription(getString(R.string.composer_add) + ", " + getString(R.string.video_composer));
        findViewById(R.id.btn_add_audio_mod).setContentDescription(getString(R.string.composer_add) + ", " + getString(R.string.audio_composer));
        boolean video = videoPage.has(), audio = audioPage.has();
        findViewById(R.id.header_mods).setVisibility(video ? View.VISIBLE : View.GONE);
        findViewById(R.id.card_video_mods).setVisibility(videoPage.has() ? View.VISIBLE : View.GONE);
        findViewById(R.id.tv_video_mods_hint).setVisibility(videoPage.has() ? View.VISIBLE : View.GONE);
        findViewById(R.id.header_audio_mods).setVisibility(audio ? View.VISIBLE : View.GONE);
        findViewById(R.id.caption_changed).setVisibility(video || audio ? View.VISIBLE : View.GONE);
        findViewById(R.id.card_changed).setVisibility(video || audio ? View.VISIBLE : View.GONE);
    }

    // ---- What adb's eq keys take, as before the composers ----

    static final String[] EQ_PRESETS = {"voice", "music", "bass", "custom"};

    /** "2,0,-1,3,1": five whole dB from -12 to 12, or null. */
    static int[] parseEqBands(String v) {
        String[] parts = v == null ? new String[0] : v.split(",");
        if (parts.length != 5) return null;
        int[] d = new int[parts.length];
        for (int i = 0; i < d.length; i++) {
            try { d[i] = Integer.parseInt(parts[i].trim()); } catch (NumberFormatException e) { return null; }
            if (d[i] < -12 || d[i] > 12) return null;
        }
        return d;
    }

    private static String joinBands(int[] d) {
        StringBuilder b = new StringBuilder();
        for (int v : d) b.append(b.length() > 0 ? "," : "").append(v);
        return b.toString();
    }

    /**
     * Adb's crop as a switch over the video chain: off turns every crop step off; edges set the first
     * one, or add one just under the source, where it cuts the screen alone at no cost. False when the
     * build has no crop.
     */
    private boolean turnCrop(Crop c) {
        if (videoPage == null || videoPage.composer().kind("crop") == null) return false;
        com.miroir.core.Composer<com.miroir.core.VideoStep> chain = videoPage.composer();
        boolean had = false;
        for (com.miroir.core.Composer.Entry<com.miroir.core.VideoStep> e : chain.chain()) had |= e.kind.id().equals("crop");
        if (c.none()) return turnMod(videoPage, "crop", false, null);
        if (!had) {
            chain.insert(chain.kind("crop"), chain.top(), c.toString());
            videoPage.changedOutside();
            return true;
        }
        return turnMod(videoPage, "crop", true, c.toString());
    }

    /** Fields are saved when they lose focus, which Done alone doesn't do. */
    private static void applyOnDone(EditText field) {
        field.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) field.clearFocus();
            return false;
        });
    }

    private void setupAutoRestart() {
        autoRestart = settings.getBoolean(Settings.KEY_AUTO_RESTART, false);
        switchAutoRestart.setChecked(autoRestart);
        switchAutoRestart.setOnCheckedChangeListener((btn, checked) -> {
            autoRestart = checked;
            settings.putBoolean(Settings.KEY_AUTO_RESTART, checked);
        });
        if (Light.ON) return;
        switchBoot.setChecked(settings.getBoolean(Settings.KEY_START_ON_BOOT, false));
        switchBoot.setOnCheckedChangeListener((btn, checked) -> setStartOnBoot(checked, true));
        refreshBootHint();
    }

    private void setStartOnBoot(boolean on, boolean ask) {
        settings.putBoolean(Settings.KEY_START_ON_BOOT, on);
        if (switchBoot.isChecked() != on) switchBoot.setChecked(on);
        refreshBootHint();
        if (on && ask && !BootReceiver.canOpenItself(this)) askOverlay();
    }

    /** What the next start of the phone will do, said under the switch. */
    private void refreshBootHint() {
        if (Light.ON || tvBootHint == null) return;
        boolean on = settings.getBoolean(Settings.KEY_START_ON_BOOT, false);
        tvBootHint.setText(!on ? R.string.boot_hint_off
            : !BootReceiver.canOpenItself(this) ? R.string.boot_hint_notify
            : cameraAlone() ? R.string.boot_hint_camera : R.string.boot_hint_screen);
    }

    /** Android 10+: opening at boot needs "Display over other apps", given in Android's settings. */
    private void askOverlay() {
        new AlertDialog.Builder(this)
            .setTitle(R.string.boot_overlay_title)
            .setMessage(R.string.boot_overlay_text)
            .setNegativeButton(R.string.not_now, null)
            .setPositiveButton(R.string.allow, (d, w) -> {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    Toast.makeText(this, R.string.boot_overlay_missing, Toast.LENGTH_LONG).show();
                }
            })
            .show();
    }

    private void setupAuth() {
        authMode = parseAuthModeName(settings.getString(Settings.KEY_AUTH_MODE, MiroirService.AuthMode.NONE.name()));

        currentPin = settings.getString(Settings.KEY_PIN, null);
        if (currentPin == null) {
            currentPin = generatePin();
            settings.putString(Settings.KEY_PIN, currentPin);
        }
        basicUser = settings.getString(Settings.KEY_BASIC_USER, "viewer");
        basicPass = settings.getString(Settings.KEY_BASIC_PASS, null);
        if (basicPass == null) {
            basicPass = generatePassword();
            settings.putString(Settings.KEY_BASIC_PASS, basicPass);
        }

        ((RadioButton) findViewById(R.id.radio_auth_none)).setText(twoLines(R.string.who_anyone, R.string.who_anyone_hint));
        ((RadioButton) findViewById(R.id.radio_auth_pin)).setText(twoLines(R.string.who_pin, R.string.who_pin_hint));
        ((RadioButton) findViewById(R.id.radio_auth_basic)).setText(twoLines(R.string.who_password, R.string.who_password_hint));
        groupAuth.check(AUTH_RADIOS[authModeToIndex(authMode)]);
        groupAuth.setOnCheckedChangeListener((g, id) -> {
            if (!picked(g, id)) return;
            for (int i = 0; i < AUTH_RADIOS.length; i++) if (AUTH_RADIOS[i] == id) setAuthMode(indexToAuthMode(i));
        });
        refreshAuthViews();

        btnPinRegen.setOnClickListener(v -> {
            currentPin = generatePin();
            settings.putString(Settings.KEY_PIN, currentPin);
            refreshAuthViews();
            applyToStream();
        });
        btnBasicRegen.setOnClickListener(v -> {
            basicPass = generatePassword();
            settings.putString(Settings.KEY_BASIC_PASS, basicPass);
            refreshAuthViews();
            applyToStream();
        });
        applyOnDone(editBasicUser);
        applyOnDone(editBasicPass);
        editBasicUser.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                basicUser = editBasicUser.getText().toString();
                settings.putString(Settings.KEY_BASIC_USER, basicUser);
                applyToStream();
            }
        });
        editBasicPass.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                basicPass = editBasicPass.getText().toString();
                settings.putString(Settings.KEY_BASIC_PASS, basicPass);
                applyToStream();
            }
        });
    }

    private static final int[] AUTH_RADIOS = {R.id.radio_auth_none, R.id.radio_auth_pin, R.id.radio_auth_basic};

    /**
     * RadioGroup.check() first reports the choice it's leaving, as if it had been picked: only a
     * choice that is now checked counts.
     */
    private static boolean picked(RadioGroup group, int id) {
        View choice = group.findViewById(id);
        return choice instanceof RadioButton && ((RadioButton) choice).isChecked();
    }

    private void setAuthMode(MiroirService.AuthMode mode) {
        if (mode == authMode) return;
        authMode = mode;
        refreshNvrDetails();
        settings.putString(Settings.KEY_AUTH_MODE, authMode.name());
        if (groupAuth.getCheckedRadioButtonId() != AUTH_RADIOS[authModeToIndex(mode)]) groupAuth.check(AUTH_RADIOS[authModeToIndex(mode)]);
        applyToStream();
        refreshAuthViews();
        if (authMode == MiroirService.AuthMode.NONE && controlRights == RemoteControl.Rights.UNLIMITED) confirmOpenControl();
    }

    private void setupControl() {
        switchControl        = findViewById(R.id.switch_control);
        groupControl         = findViewById(R.id.group_control);
        controlSources       = findViewById(R.id.control_sources);
        controlWireless      = findViewById(R.id.control_wireless);
        tvControlEither      = findViewById(R.id.tv_control_either);
        tvAccessibilityStatus = findViewById(R.id.tv_accessibility_status);
        tvWirelessStatus     = findViewById(R.id.tv_wireless_status);
        tvControlHttp        = findViewById(R.id.tv_control_http);
        btnAccessibility     = findViewById(R.id.btn_accessibility);
        btnWireless          = findViewById(R.id.btn_wireless);
        boolean supported = remote() != null && getResources().getBoolean(R.bool.control_supported);
        findViewById(R.id.section_control).setVisibility(supported ? View.VISIBLE : View.GONE);
        controlRights = supported ? RemoteControl.Rights.parse(settings.getString(Settings.KEY_CONTROL, null))
            : RemoteControl.Rights.NONE;

        ((RadioButton) findViewById(R.id.radio_control_ask)).setText(twoLines(R.string.control_ask, R.string.control_ask_hint));
        ((RadioButton) findViewById(R.id.radio_control_anyone)).setText(twoLines(R.string.control_anyone, R.string.control_anyone_hint));
        switchControl.setOnCheckedChangeListener((b, on) -> {
            if (on == (controlRights != RemoteControl.Rights.NONE)) return;
            setControlRights(on ? RemoteControl.Rights.REQUEST : RemoteControl.Rights.NONE);
            // Nothing to send touches with yet: say what's needed
            if (on && !remote().accessibilityEnabled(this) && !remote().wirelessSetUp(this)) explainControl();
        });
        groupControl.setOnCheckedChangeListener((g, id) -> {
            if (!picked(g, id)) return;
            RemoteControl.Rights picked = id == R.id.radio_control_anyone ? RemoteControl.Rights.UNLIMITED : RemoteControl.Rights.REQUEST;
            if (picked == controlRights || controlRights == RemoteControl.Rights.NONE) return;
            if (picked == RemoteControl.Rights.UNLIMITED && authMode == MiroirService.AuthMode.NONE) confirmOpenControl();
            else setControlRights(picked);
        });
        btnAccessibility.setOnClickListener(v -> explainControl());
        // Off unless asked: names the app in front through the accessibility service
        switchFrontApp = findViewById(R.id.switch_front_app);
        frontApp = supported && settings.getBoolean(Settings.KEY_FRONT_APP, false);
        switchFrontApp.setChecked(frontApp);
        switchFrontApp.setOnCheckedChangeListener((btn, checked) -> {
            frontApp = checked;
            settings.putBoolean(Settings.KEY_FRONT_APP, checked);
            applyToStream();
        });
        if (!Light.ON) btnWireless.setOnClickListener(v -> startActivity(new Intent(this, ControlSetupActivity.class)));
        refreshControlViews();
    }

    /** Works during a stream too, so control can be taken away at any time. */
    private void setControlRights(RemoteControl.Rights rights) {
        controlRights = rights;
        settings.putString(Settings.KEY_CONTROL, rights.name());
        if (isStreaming) {
            startService(new Intent(this, MiroirService.class).setAction(MiroirService.ACTION_CONTROL_RIGHTS)
                .putExtra(MiroirService.EXTRA_CONTROL, rights.name()));
        }
        refreshControlViews();
    }

    private void refreshControlViews() {
        boolean on = controlRights != RemoteControl.Rights.NONE;
        if (switchControl.isChecked() != on) switchControl.setChecked(on);
        int radio = controlRights == RemoteControl.Rights.UNLIMITED ? R.id.radio_control_anyone : R.id.radio_control_ask;
        if (on && groupControl.getCheckedRadioButtonId() != radio) groupControl.check(radio);
        refreshSummaries();
        controlSources.setVisibility(on ? View.VISIBLE : View.GONE);
        RemoteControl remote = remote();
        boolean accessibility = remote != null && remote.accessibilityEnabled(this);
        boolean wireless = remote != null && remote.wirelessSetUp(this);
        tvControlEither.setText(accessibility || wireless ? R.string.control_ready : R.string.control_needs);
        tvControlEither.setTextColor(themeColor(accessibility || wireless ? R.attr.appGood : R.attr.appBad));
        tvControlEither.setVisibility(on ? View.VISIBLE : View.GONE);
        // A tick for what's on, a button for what isn't
        findViewById(R.id.iv_accessibility_on).setVisibility(accessibility ? View.VISIBLE : View.GONE);
        btnAccessibility.setVisibility(accessibility ? View.GONE : View.VISIBLE);
        // Android 10 and older can only be paired over a cable
        controlWireless.setVisibility(remote != null && remote.wirelessSupported() ? View.VISIBLE : View.GONE);
        checkWireless();
        RemoteControl.Wireless state = remote != null ? remote.wireless(this) : RemoteControl.Wireless.UNSUPPORTED;
        boolean trouble = state == RemoteControl.Wireless.DEBUGGING_OFF || state == RemoteControl.Wireless.NOT_FOUND
            || state == RemoteControl.Wireless.PAIRING_LOST;
        // Ticked only once it has really connected, not because it was set up once
        findViewById(R.id.iv_wireless_on).setVisibility(state == RemoteControl.Wireless.ON ? View.VISIBLE : View.GONE);
        // What it adds, how the check is going, or what's wrong with it
        tvWirelessStatus.setText(!wireless ? R.string.perm_wireless_hint : ControlSetupActivity.label(state, true));
        tvWirelessStatus.setTextColor(themeColor(trouble ? R.attr.appBad : R.attr.appTextMuted));
        btnWireless.setText(wireless ? R.string.setup_manage : R.string.setup_open);
        tvControlHttp.setVisibility(on && !httpsEnabled ? View.VISIBLE : View.GONE);
    }

    /** The remote control, when this build has it. */
    private static RemoteControl remote() { return MiroirService.remoteControl(); }

    /** Connects to wireless debugging while the remote control page shows it, to show whether it works. */
    private void checkWireless() {
        if (layout == null || switchControl == null) return;
        boolean want = isResumed && layout.page() == AdaptiveLayout.BROWSERS
            && controlRights != RemoteControl.Rights.NONE && remote() != null && remote().wirelessSetUp(this);
        if (want == checkingWireless) return;
        checkingWireless = want;
        if (want) remote().holdWireless(this, wirelessCheck); else if (remote() != null) remote().releaseWireless(wirelessCheck);
    }

    /** Unlimited control without a PIN or login hands the phone to the whole network. */
    private void confirmOpenControl() {
        new AlertDialog.Builder(this)
            .setTitle(R.string.control_open_title)
            .setMessage(R.string.control_open_message)
            .setPositiveButton(R.string.control_allow_all, (d, w) -> setControlRights(RemoteControl.Rights.UNLIMITED))
            .setNegativeButton(android.R.string.cancel, (d, w) -> d.cancel())
            .setOnCancelListener(d -> setControlRights(
                controlRights == RemoteControl.Rights.NONE ? controlRights : RemoteControl.Rights.REQUEST))
            .show();
    }

    private void explainControl() {
        if (Light.ON) return;
        String message = getString(R.string.control_why);
        // Only apps installed from a file are restricted, but there's no way to tell beforehand
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            message += "\n\n" + getString(R.string.control_why_restricted);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this)
            .setTitle(R.string.control_accessibility)
            .setMessage(message)
            .setPositiveButton(R.string.control_open_settings, (d, w) ->
                openSettings(highlight(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS),
                    remote().accessibilityService(this))))
            .setNegativeButton(android.R.string.cancel, null);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            b.setNeutralButton(R.string.control_app_info, (d, w) -> openSettings(new Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))));
        }
        b.show();
    }

    /**
     * Asks Android's settings to scroll to a row and flash it. Not a documented call, but it's how
     * their own search does it; a phone that doesn't know it just opens the page.
     */
    static Intent highlight(Intent settings, String row) {
        Bundle args = new Bundle();
        args.putString(":settings:fragment_args_key", row);
        return settings.putExtra(":settings:fragment_args_key", row).putExtra(":settings:show_fragment_args", args);
    }

    private void openSettings(Intent intent) {
        try {
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** The same question as the notification, for when the app is on screen. */
    private void showControlRequest() {
        if (controlDialog != null) { controlDialog.dismiss(); controlDialog = null; }
        MiroirService.ControlRequest r = MiroirService.controlRequest();
        if (r == null || !isResumed) return;
        controlDialog = new AlertDialog.Builder(this)
            .setTitle(R.string.control_request_title)
            .setMessage(getString(R.string.control_request_text, r.who))
            .setCancelable(false)
            .setPositiveButton(R.string.allow, (d, w) -> answerControl(r.id, MiroirService.ACTION_CONTROL_ALLOW))
            .setNegativeButton(R.string.deny, (d, w) -> answerControl(r.id, MiroirService.ACTION_CONTROL_DENY))
            .show();
    }

    private void answerControl(int id, String action) {
        startService(new Intent(this, MiroirService.class).setAction(action).putExtra(MiroirService.EXTRA_CONTROL_ID, id));
    }

    private void refreshAuthViews() {
        layoutPinRow.setVisibility(authMode == MiroirService.AuthMode.PIN ? View.VISIBLE : View.GONE);
        layoutBasicRow.setVisibility(authMode == MiroirService.AuthMode.BASIC ? View.VISIBLE : View.GONE);
        findViewById(R.id.card_pin).setVisibility(authMode == MiroirService.AuthMode.NONE ? View.GONE : View.VISIBLE);
        tvPin.setText(currentPin);
        setIfChanged(editBasicUser, basicUser);
        setIfChanged(editBasicPass, basicPass);
        refreshSummaries();
    }

    /** The current choices, shown under each setting's name in the list. */
    private void refreshSummaries() {
        if (pushPage != null) pushPage.refresh();
        // What the encoder makes shows once it has settled, a moment after the stream starts
        refreshProfileViews(h264Now());
        refreshHome();
        String picture = soundOnly ? getString(R.string.source_none) : getString(R.string.summary_pair, sizeName(), fpsText());
        // Where the phone has a camera to pick, the source first
        if (!soundOnly && cameraSource != null && findViewById(R.id.btn_source_camera).getVisibility() == View.VISIBLE)
            picture = getString(R.string.summary_pair, cameraSource.summary(), picture);
        layout.setSummary(AdaptiveLayout.PICTURE, picture);
        refreshMods();
        String sound = getString(!audioEnabled ? R.string.source_none
            : MiroirService.CODEC_OPUS.equals(soundPage.ends().codec()) ? R.string.codec_opus : R.string.codec_pcm);
        if (audioEnabled && SoundEnds.MIC.equals(soundSource())) sound = getString(R.string.summary_pair, sound, getString(R.string.sound_from_mic));
        layout.setSummary(AdaptiveLayout.SOUND, sound);
        String who = getString(authMode == MiroirService.AuthMode.PIN ? R.string.who_pin
            : authMode == MiroirService.AuthMode.BASIC ? R.string.who_password : R.string.who_anyone);
        String network = getString(R.string.port_summary, selectedPort);
        if (httpsEnabled) network = getString(R.string.summary_pair, network, getString(R.string.https_label));
        if (internetViewers) network = getString(R.string.summary_pair, network, getString(R.string.internet_summary));
        com.miroir.core.Mdns mdns = MiroirService.mdnsModule();
        if (mdns != null && mdnsEnabled) network = getString(R.string.summary_pair, network, mdns.claimedHost() != null
            ? mdns.claimedHost() : "miroir.local");
        layout.setSummary(AdaptiveLayout.NETWORK, network);
        // Each target's row: on or off, and what guards it or what it does
        String on = getString(R.string.control_on), off = getString(R.string.control_off);
        String browsers = browsersEnabled ? getString(R.string.summary_pair, on, who) : off;
        if (browsersEnabled && controlRights != RemoteControl.Rights.NONE)
            browsers = getString(R.string.summary_pair, browsers, getString(R.string.section_control));
        layout.setSummary(AdaptiveLayout.BROWSERS, browsers);
        layout.setSummary(AdaptiveLayout.DIRECT, directLinksEnabled ? getString(R.string.summary_pair, on, who) : off);
        layout.setSummary(AdaptiveLayout.RTSP, rtspEnabled ? getString(R.string.summary_pair, on, who) : off);
        layout.setSummary(AdaptiveLayout.ONVIF, !onvifEnabled ? off : getString(R.string.summary_pair, on,
            motionEnabled ? getString(R.string.nvr_summary_motion) : who));
        refreshRtmpState();
        if (whipPage != null) layout.setSummary(AdaptiveLayout.WHIP, whipPage.summary(on, off));
        // Light serves browsers alone: its row says who may watch
        if (Light.ON) layout.setSummary(AdaptiveLayout.TARGETS, who);
        refreshBrowsersOff();
        if (castPage != null) {
            java.util.List<String> to = new java.util.ArrayList<>();
            if (browsersEnabled) to.add(getString(R.string.targets_browsers));
            if (directLinksEnabled) to.add(getString(R.string.direct_links_label));
            to.addAll(castPage.tvs());
            if (rtspEnabled) to.add("RTSP");
            if (onvifEnabled) to.add("ONVIF");
            if (rtmpEnabled) to.add("RTMP");
            if (whipPage != null && whipPage.on()) to.add(getString(R.string.whip_label));
            if (pushPage != null) to.addAll(pushPage.namesOn());
            layout.setSummary(AdaptiveLayout.TARGETS, android.text.TextUtils.join(", ", to));
        }
        String theme = settings.getString(Settings.KEY_THEME, "system");
        for (int i = 0; i < THEME_KEYS.length; i++)
            if (THEME_KEYS[i].equals(theme)) ((TextView) findViewById(R.id.summary_theme)).setText(THEME_LABELS[i]);
    }

    private static void setIfChanged(TextView et, String value) {
        if (!et.getText().toString().equals(value)) et.setText(value);
    }

    private static MiroirService.AuthMode parseAuthModeName(String name) {
        try {
            return MiroirService.AuthMode.valueOf(name);
        } catch (Exception e) {
            return MiroirService.AuthMode.NONE;
        }
    }

    private static int authModeToIndex(MiroirService.AuthMode mode) {
        switch (mode) {
            case PIN:   return 1;
            case BASIC: return 2;
            default:    return 0;
        }
    }

    private static MiroirService.AuthMode indexToAuthMode(int pos) {
        switch (pos) {
            case 1:  return MiroirService.AuthMode.PIN;
            case 2:  return MiroirService.AuthMode.BASIC;
            default: return MiroirService.AuthMode.NONE;
        }
    }

    private String generatePin() {
        return String.format(Locale.US, "%06d", secureRandom.nextInt(1_000_000));
    }

    private String generatePassword() {
        byte[] raw = new byte[9];
        secureRandom.nextBytes(raw);
        return android.util.Base64.encodeToString(raw,
            android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
    }

    private void validateAndApplyPort() {
        String text = editPort.getText().toString().trim();
        try {
            int port = Integer.parseInt(text);
            if (port < 1 || port > 65535) {
                Toast.makeText(this, R.string.port_invalid, Toast.LENGTH_SHORT).show();
                editPort.setText(String.valueOf(selectedPort));
            } else {
                selectedPort = port;
                settings.putInt(Settings.KEY_PORT, selectedPort);
                refreshRtspAddress();
                applyToStream();
                refreshSummaries();
            }
        } catch (NumberFormatException e) {
            editPort.setText(String.valueOf(selectedPort));
        }
    }

    private void shareUrl() {
        if (currentUrl.isEmpty()) return;
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, getString(R.string.share_text, currentUrl));
        share.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.share_subject));
        startActivity(Intent.createChooser(share, getString(R.string.share_url_title)));
    }

    private void openInBrowser() {
        if (currentUrl.isEmpty()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)));
        } catch (Exception e) {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.stream_url), currentUrl));
            Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
        }
    }

    private void requestCapturePermission() {
        validateAndApplyPort();
        // Tapping Start doesn't remove focus, so save a field that's still being edited
        saveFocusedField();
        // A build without screen capture streams the camera, or else the microphone
        if (com.miroir.core.Modules.first(com.miroir.core.Screen.class) == null) {
            if (com.miroir.core.Modules.first(com.miroir.core.Camera.class) != null) startCameraService();
            else if (canRecordAudio()) startMicService();
            else audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO);
            return;
        }
        // The camera instead of the screen needs nothing of the screen: no capture prompt
        if (cameraAlone()) {
            startCameraService();
            return;
        }
        if (micAlone()) {
            if (canRecordAudio()) startMicService();
            else audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO);
            return;
        }
        if (audioEnabled && !canRecordAudio()) {
            audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO);
        } else {
            launchCapturePermission();
        }
    }

    private void saveFocusedField() {
        View focused = getCurrentFocus();
        if (focused instanceof EditText) focused.clearFocus();
    }

    private boolean canRecordAudio() {
        return ActivityCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO)
            == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void launchCapturePermission() {
        MediaProjectionManager mpm =
            (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        try {
            projectionLauncher.launch(mpm.createScreenCaptureIntent());
        } catch (android.content.ActivityNotFoundException e) {
            // Some TVs leave out the screen capture question, and with it screen capture
            Toast.makeText(this, R.string.no_capture_prompt, Toast.LENGTH_LONG).show();
            ErrorReporter.get().error(ErrorReporter.Source.SCREEN_CAPTURE, "This device has no screen capture prompt", e);
        }
    }

    /** The camera instead of the screen, with the camera allowed. */
    private boolean cameraAlone() {
        return !Light.ON && cameraSource != null && cameraSource.mode() == Compositor.INSTEAD
            && ActivityCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void startMicService() {
        Intent svc = new Intent(this, MiroirService.class).setAction(MiroirService.ACTION_START_MIC);
        putSettings(svc);
        svc.putExtra(MiroirService.EXTRA_CONTROL, controlRights.name());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
        else startService(svc);
        isStreaming = true;
        updateStatusRunning();
    }

    private void startCameraService() {
        Intent svc = new Intent(this, MiroirService.class).setAction(MiroirService.ACTION_START_CAMERA);
        putSettings(svc);
        svc.putExtra(MiroirService.EXTRA_CONTROL, controlRights.name());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
        else startService(svc);
        isStreaming = true;
        updateStatusRunning();
    }

    /**
     * Opened by BootReceiver after the phone started, or from its notification. The camera needs
     * Miroir on screen as it starts, so it shows over the lock screen for that moment only, then
     * steps back; the screen's capture prompt waits for a tap, never over the lock screen.
     */
    private void bootStart() {
        ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(BootReceiver.NOTIFICATION_ID);
        boolean overLock = BootReceiver.claim() && cameraAlone();
        if (overLock) showOverLock(true);
        startIfStopped();
        if (overLock) tvStatus.postDelayed(() -> {
            showOverLock(false);
            if (MiroirService.isCameraOnly()) moveTaskToBack(true);
        }, 3000);
    }

    @SuppressWarnings("deprecation")
    private void showOverLock(boolean on) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(on);
            setTurnScreenOn(on);
        } else if (on) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
    }

    private void startStreamingService(int resultCode, Intent data) {
        Intent svc = new Intent(this, MiroirService.class);
        svc.setAction(MiroirService.ACTION_START);
        svc.putExtra(MiroirService.EXTRA_RESULT_CODE, resultCode);
        svc.putExtra(MiroirService.EXTRA_DATA, data);
        putSettings(svc);
        svc.putExtra(MiroirService.EXTRA_CONTROL, controlRights.name());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
        else startService(svc);
        isStreaming = true;
        updateStatusRunning();
    }

    private void putSettings(Intent svc) {
        svc.putExtra(MiroirService.EXTRA_PORT, selectedPort);
        svc.putExtra(MiroirService.EXTRA_QUALITY, selectedQuality);
        svc.putExtra(MiroirService.EXTRA_AUTO_QUALITY, autoQuality);
        svc.putExtra(MiroirService.EXTRA_AUTO_LOCKS, autoLocks);
        svc.putExtra(MiroirService.EXTRA_FIT_VIEWER, fitViewer);
        if (cameraSource != null) cameraSource.putExtras(svc);
        svc.putExtra(MiroirService.EXTRA_FPS, fpsNow());
        svc.putExtra(MiroirService.EXTRA_FRAME_MS, frameMs);
        svc.putExtra(MiroirService.EXTRA_H264_PROFILE, h264Profile);
        svc.putExtra(MiroirService.EXTRA_AUDIO, audioEnabled);
        svc.putExtra(MiroirService.EXTRA_HTTPS, httpsEnabled);
        svc.putExtra(MiroirService.EXTRA_HTTPS_USER_CERT, !Light.ON && httpsEnabled && MiroirService.access().certificateChanged(this) != 0);
        svc.putExtra(MiroirService.EXTRA_KEEP_AWAKE, keepAwake);
        svc.putExtra(MiroirService.EXTRA_MDNS, mdnsEnabled);
        svc.putExtra(MiroirService.EXTRA_NETWORKS, NetworkGate.toCsv(networks));
        svc.putExtra(MiroirService.EXTRA_INTERNET, internetViewers);
        svc.putExtra(MiroirService.EXTRA_RTSP, rtspEnabled);
        svc.putExtra(MiroirService.EXTRA_ONVIF, onvifEnabled);
        svc.putExtra(MiroirService.EXTRA_RTMP, rtmpEnabled);
        svc.putExtra(MiroirService.EXTRA_RTMP_URL, rtmpUrl);
        svc.putExtra(MiroirService.EXTRA_RTMP_KEY, rtmpKey);
        PushPage.put(svc, pushPage);
        if (whipPage != null) whipPage.putExtras(svc);
        svc.putExtra(MiroirService.EXTRA_BROWSERS, browsersEnabled);
        svc.putExtra(MiroirService.EXTRA_DIRECT_LINKS, directLinksEnabled);
        svc.putExtra(MiroirService.EXTRA_MOTION, motionEnabled);
        svc.putExtra(MiroirService.EXTRA_MOTION_SENSITIVITY, motionSensitivity);
        svc.putExtra(MiroirService.EXTRA_MOTION_HOLD, motionHold);
        svc.putExtra(MiroirService.EXTRA_NVR_CONTROL, nvrControlEnabled);
        svc.putExtra(MiroirService.EXTRA_VIDEO_MODS, settings.getString(Settings.KEY_VIDEO_MODS, "[]"));
        svc.putExtra(MiroirService.EXTRA_SOUND_ONLY, soundOnly);
        svc.putExtra(MiroirService.EXTRA_AV_MODE, avMode);
        svc.putExtra(MiroirService.EXTRA_SHARE_DIAGNOSTICS, shareDiagnostics);
        svc.putExtra(MiroirService.EXTRA_FRONT_APP, frontApp);
        svc.putExtra(MiroirService.EXTRA_VIDEO_CODEC, videoCodec);
        soundPage.ends().putExtras(svc);
        svc.putExtra(MiroirService.EXTRA_AUDIO_MODS, settings.getString(Settings.KEY_AUDIO_MODS, "[]"));
        svc.putExtra(MiroirService.EXTRA_MAX_WIDTH, maxWidthPref);
        svc.putExtra(MiroirService.EXTRA_MAX_HEIGHT, maxHeightPref);
        svc.putExtra(MiroirService.EXTRA_EXACT_SIZE, exactSize);
        svc.putExtra(MiroirService.EXTRA_SIZE_PX, sizePx);
        svc.putExtra(MiroirService.EXTRA_SIZE_PERCENT, sizePercent);
        svc.putExtra(MiroirService.EXTRA_AUTH_MODE, authMode.name());
        svc.putExtra(MiroirService.EXTRA_PIN, currentPin);
        svc.putExtra(MiroirService.EXTRA_BASIC_USER, basicUser);
        svc.putExtra(MiroirService.EXTRA_BASIC_PASS, basicPass);
    }

    private final Runnable sendSettings = () -> {
        if (!isStreaming) return;
        Intent svc = new Intent(this, MiroirService.class).setAction(MiroirService.ACTION_SETTINGS);
        putSettings(svc);
        startService(svc);
    };

    /**
     * Passes the settings on to a running stream, which works out what changed. A moment later, so
     * a preset or a dragged slider counts as one change.
     */
    private void applyToStream() {
        if (!isStreaming) return;
        // Streaming from the microphone alone, and now asked for the picture or the phone's sound: those need the capture
        if (MiroirService.isMicOnly() && !micAlone()) launchCapturePermission();
        tvStatus.removeCallbacks(sendSettings);
        tvStatus.postDelayed(sendSettings, 250);
        updateUrlDisplay(currentHost);
    }

    /** The stream couldn't take the new port or HTTPS: show the ones it still has. */
    private void showKeptAddress() {
        selectedPort = MiroirService.port();
        settings.putInt(Settings.KEY_PORT, selectedPort);
        editPort.setText(String.valueOf(selectedPort));
        httpsEnabled = MiroirService.isHttpsEnabled();
        switchHttps.setChecked(httpsEnabled);
        refreshSummaries();
        updateUrlDisplay(currentHost);
    }

    private void stopStreaming() {
        Intent svc = new Intent(this, MiroirService.class);
        svc.setAction(MiroirService.ACTION_STOP);
        startService(svc);
        isStreaming = false;
        updateStatusStopped();
    }

    private void updateStatusRunning() {
        refreshAvViews();
        btnToggle.setText(R.string.stop_streaming);
        btnToggle.setBackgroundColor(themeColor(R.attr.appBad));
        btnPause.setVisibility(View.VISIBLE);
        refreshPauseButton();
        refreshLightButton();
        refreshViewers();
        updateUrlDisplay(defaultHost());
        refreshKeepScreenOn();
        refreshHome();
    }

    private void updateStatusStopped() {
        refreshAvViews();
        tvViewers.setVisibility(View.GONE);
        if (viewersDialog != null) viewersDialog.dismiss();
        showStatus(R.string.status_stopped, R.attr.appTextMuted);
        btnToggle.setText(R.string.start_streaming);
        btnToggle.setBackgroundColor(themeColor(R.attr.appPrimary));
        btnPause.setVisibility(View.GONE);
        btnLight.setVisibility(View.GONE);
        refreshAutoNow();
        currentUrl = "";
        refreshUrlViews();
        refreshKeepScreenOn();
        refreshHome();
    }

    /**
     * Only while a camera with a light is in the stream. Lit, it turns yellow; the same switch as a
     * viewer's camera menu, so a change from there shows here too.
     */
    private void refreshLightButton() {
        boolean shown = isStreaming && MiroirService.lightOffered(), on = shown && MiroirService.lightOn();
        btnLight.setVisibility(shown ? View.VISIBLE : View.GONE);
        if (!shown) return;
        android.content.res.ColorStateList bg = on ? ColorStateList.valueOf(ContextCompat.getColor(this, R.color.light_lit))
            : ((com.google.android.material.button.MaterialButton) btnPause).getBackgroundTintList();
        android.content.res.ColorStateList fg = on ? ColorStateList.valueOf(ContextCompat.getColor(this, R.color.on_light_lit))
            : btnPause.getTextColors();
        btnLight.setBackgroundTintList(bg);
        btnLight.setTextColor(fg);
        btnLight.setIconTint(fg);
        // An icon alone: says what a tap does, as the notification's action does
        String does = getString(on ? R.string.light_off : R.string.light_on);
        btnLight.setContentDescription(does);
        if (android.os.Build.VERSION.SDK_INT >= 26) btnLight.setTooltipText(does);
    }

    private void refreshPauseButton() {
        boolean paused = MiroirService.isPaused();
        btnPause.setText(paused ? R.string.resume : R.string.pause);
        showStatus(paused ? R.string.state_paused : R.string.state_live, paused ? R.attr.appTextMuted : R.attr.appGood);
    }

    /** Android lets people double the size of text: buttons shrink theirs to fit, and labels go above what they name. */
    private void fitLargeText() {
        float dp = getResources().getDisplayMetrics().density;
        for (int id : new int[]{R.id.btn_codec_mjpeg, R.id.btn_codec_h264, R.id.btn_unit_percent, R.id.btn_unit_px,
                R.id.btn_cert_follow, R.id.btn_cert_import, R.id.btn_share, R.id.btn_copy, R.id.btn_add_pin, R.id.btn_toggle, R.id.btn_pause}) {
            float size = id == R.id.btn_toggle || id == R.id.btn_pause ? 18 : id == R.id.btn_share || id == R.id.btn_copy || id == R.id.btn_add_pin ? 16 : 14;
            int max = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, getResources().getDisplayMetrics()));
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration((Button) findViewById(id),
                Math.min(Math.round(11 * dp), max - 1), max, 1, TypedValue.COMPLEX_UNIT_PX);
        }
        if (!bigText()) return;
        View addPin = findViewById(R.id.btn_add_pin);
        ((ViewGroup) addPin.getParent()).removeView(addPin);
        LinearLayout.LayoutParams pinParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(56 * dp));
        pinParams.topMargin = Math.round(8 * dp);
        ((ViewGroup) findViewById(R.id.tv_home_access).getParent()).addView(addPin, pinParams);
        for (int id : new int[]{R.id.row_cert_status, R.id.layout_pin_row}) {
            LinearLayout row = findViewById(id);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setGravity(android.view.Gravity.START);
            row.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        // The bars' names get their own line, above the value and its lock
        for (int id : new int[]{R.id.tv_size_label, R.id.tv_fps_label, R.id.tv_quality_label}) {
            View name = findViewById(id);
            ViewGroup header = (ViewGroup) name.getParent(), body = (ViewGroup) header.getParent();
            header.removeView(name);
            header.addView(new View(this), 0, new LinearLayout.LayoutParams(0, 0, 1));
            body.addView(name, body.indexOfChild(header), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        // Already big: the values on the bars only grow a little
        for (int id : new int[]{R.id.value_quality, R.id.value_size, R.id.value_fps})
            ((TextView) findViewById(id)).setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
        LinearLayout cert = findViewById(R.id.row_cert);
        cert.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < cert.getChildCount(); i++)
            cert.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(48 * dp)));
    }

    /** Android's text size is set to 130% or more. */
    private boolean bigText() { return getResources().getConfiguration().fontScale >= 1.3f; }

    /** Screen readers say it each time it's set, so only when it's something new. */
    private void showStatus(int text, int color) {
        if (!getString(text).contentEquals(tvStatus.getText())) tvStatus.setText(text);
        tvStatus.setTextColor(themeColor(color));
        androidx.core.view.ViewCompat.setBackgroundTintList(findViewById(R.id.dot_status),
            android.content.res.ColorStateList.valueOf(themeColor(color)));
    }

    private void refreshKeepScreenOn() {
        int flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (isStreaming && keepAwake) getWindow().addFlags(flag); else getWindow().clearFlags(flag);
    }

    private void showErrorDialog(ErrorReporter.AppError error) {
        if (isFinishing() || isDestroyed()) return;
        String body = error.message + (error.detail != null && !error.detail.isEmpty()
            ? "\n\n" + error.detail.substring(0, Math.min(400, error.detail.length()))
            : "");
        String copyText = "[" + error.source.label + " / " + error.level.name() + "]\n" + body;
        new AlertDialog.Builder(this)
            .setTitle(error.source.label + ": " + error.level.name())
            .setMessage(body)
            .setPositiveButton(R.string.dismiss, null)
            .setNegativeButton(R.string.copy, (d, w) -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("Miroir error", copyText));
                Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show();
            })
            .setNeutralButton(R.string.stop_stream, (d, w) -> { if (isStreaming) stopStreaming(); })
            .show();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Handled here (see configChanges) so rotating doesn't recreate the activity
        layout.apply(newConfig);
        // Turned or unfolded: a share of the screen is another number of pixels now
        refreshSizeViews();
        refreshSummaries();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        layout.save(out);
    }

    @Override
    protected void onResume() {
        super.onResume();
        shown = true;
        isResumed = true;
        if (remote() != null) remote().setScreenListener(this::refreshControlViews);
        if (!Light.ON) checkWireless();
        // Another copy of this screen may have started the stream, such as from a shortcut
        if (!isStreaming && MiroirService.isStreamActive()) showActiveStream();
        // Back from Android's overlay setting, maybe
        refreshBootHint();
        checkCertFile();
        // Back from Android's accessibility settings, maybe
        refreshControlViews();
        showControlRequest();
        if (pendingAutoRestart) {
            pendingAutoRestart = false;
            if (!isStreaming) requestCapturePermission();
        }
        soundPage.meter(true);
        if (diagnosticsPage != null) diagnosticsPage.shown(true);
        refreshRtmpState();
    }

    @Override
    protected void onPause() {
        super.onPause();
        shown = false;
        isResumed = false;
        if (remote() != null) remote().setScreenListener(null);
        checkWireless();
        if (isStreaming) saveFocusedField();
        if (controlDialog != null) { controlDialog.dismiss(); controlDialog = null; }
        soundPage.meter(false);
        if (diagnosticsPage != null) diagnosticsPage.shown(false);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // Held by the app-wide reporter: kept, it would keep this whole screen after a theme change
        ErrorReporter.get().removeListener(errorListener);
        // Leaving the app doesn't stop the stream
        try { unregisterReceiver(stoppedReceiver); } catch (Exception ignored) {}
        if (castPage != null) castPage.destroy();
        if (diagnosticsPage != null) diagnosticsPage.destroy();
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (AdaptiveLayout.isTv(this) && TvFocus.left(this, e)) return true;
        return super.dispatchKeyEvent(e);
    }

}
