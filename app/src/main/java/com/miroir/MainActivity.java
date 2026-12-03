package com.miroir;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioFormat;
import android.media.projection.MediaProjectionManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final String TAG          = "Miroir";
    private static final int    DEFAULT_PORT = 8080;

    private static final SecureRandom secureRandom = new SecureRandom();

    private static final int[] SAMPLE_RATES = {16000, 22050, 44100, 48000};
    private static final int[][] RESOLUTIONS = {{854, 480}, {1280, 720}, {1920, 1080}};

    /** Video/audio profiles. Auth and port are deliberately not part of a preset:
     *  applying one (or launching it from a shortcut) must never silently turn off
     *  authentication or move the stream to a different port. */
    private enum Preset {
        PRESENTATION (15, 70, false, true,  1280, 720,  44100),
        GAMING       (60, 85, true,  true,  1920, 1080, 48000),
        DASHBOARD    (5,  50, false, true,  1280, 720,  44100),
        LOW_BANDWIDTH(10, 40, false, false, 854,  480,  44100);

        final int fps, quality, maxW, maxH, sampleRate;
        final boolean audio, keepAwake;

        Preset(int fps, int quality, boolean audio, boolean keepAwake, int maxW, int maxH, int sampleRate) {
            this.fps = fps; this.quality = quality; this.audio = audio; this.keepAwake = keepAwake;
            this.maxW = maxW; this.maxH = maxH; this.sampleRate = sampleRate;
        }
    }

    private TextView tvStatus, tvUrl, tvUrlLabel, tvUrlHint, tvQuality, tvFpsLabel, tvPin, tvPinSimple;
    private Button   btnToggle, btnFps5, btnFps10, btnFps15, btnFps24, btnFps30, btnFps60;
    private Button   btnPinRegen, btnPinRegenSimple, btnBasicRegen, btnBasicRegenSimple;
    private SeekBar      seekBarQuality;
    private SwitchCompat switchAudio;
    private SwitchCompat switchAutoRestart;
    private SwitchCompat switchHttps;
    private SwitchCompat switchKeepAwake;
    private Button     btnTabSimple, btnTabAdvanced;
    private LinearLayout layoutSimple, layoutAdvanced;
    private Button     btnPresetPres, btnPresetGaming, btnPresetDashboard, btnPresetLowBW;
    private Spinner  spinnerSampleRate, spinnerChannels, spinnerEncoding, spinnerAuthMode;
    private ImageButton btnIpDropdown;
    private Spinner  spinnerAuthModeSimple;
    private Spinner  spinnerResolution;
    private ImageButton  btnQrCode;
    private EditText editPort, editBasicUser, editBasicPass, editBasicUserSimple, editBasicPassSimple;
    private View     layoutPinRow, layoutPinRowSimple, layoutBasicRow, layoutBasicRowSimple;

    private Settings settings;

    private boolean isStreaming        = false;
    private boolean autoRestart        = false;
    private int     selectedFps        = 24;
    private boolean audioEnabled       = true;
    private boolean httpsEnabled       = false;
    private boolean keepAwake          = true;
    private int     selectedSampleRate = 44100;
    private int     selectedChannels   = 2;
    private int     selectedEncoding   = AudioFormat.ENCODING_PCM_16BIT;
    private int     selectedPort       = DEFAULT_PORT;
    private int     maxWidthPref     = 1280;
    private int     maxHeightPref    = 720;
    private String  currentUrl         = "";
    private boolean isResumed          = false;
    private boolean pendingAutoRestart = false;

    private MiroirService.AuthMode authMode  = MiroirService.AuthMode.NONE;
    private String currentPin;
    private String basicUser;
    private String basicPass;

    private final BroadcastReceiver stoppedReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (MiroirService.ACTION_STOPPED.equals(intent.getAction())) {
                isStreaming = false;
                updateStatusStopped();
                // Only restart when the system ended the stream, not when the user hit
                // Stop (in the app or from the notification).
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
                Toast.makeText(this, "Screen capture permission denied", Toast.LENGTH_SHORT).show();
            }
        });

    // RECORD_AUDIO is a dangerous permission and is required for AudioPlaybackCaptureConfiguration
    // even though it captures device playback, not the microphone. Without this, AudioRecord
    // construction throws SecurityException and audio silently never works.
    private final ActivityResultLauncher<String> audioPermissionLauncher =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (!granted) {
                Toast.makeText(this, "Audio permission denied, streaming without audio", Toast.LENGTH_SHORT).show();
            }
            launchCapturePermission();
        });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        settings = new Settings(this);

        bindViewsAndListeners();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(this,
                new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        ErrorReporter.get().init(this);
        ErrorReporter.get().addListener(error -> {
            if (error.level == ErrorReporter.Level.ERROR || error.level == ErrorReporter.Level.FATAL) {
                runOnUiThread(() -> showErrorDialog(error));
            }
        });

        // Registered for the whole activity lifetime (not just while resumed) so a stream
        // the system ends while the app is in the background still updates the UI.
        ContextCompat.registerReceiver(this, stoppedReceiver,
            new IntentFilter(MiroirService.ACTION_STOPPED), ContextCompat.RECEIVER_NOT_EXPORTED);

        if (MiroirService.isStreamActive()) {
            // Reopened while a stream is still running: show it instead of "stopped".
            // HTTPS always starts off in the UI, so take the live value from the service.
            isStreaming  = true;
            httpsEnabled = MiroirService.isHttpsEnabled();
            switchHttps.setChecked(httpsEnabled);
            updateStatusRunning();
        } else {
            updateStatusStopped();
        }
        // Only on a fresh launch: if the activity is recreated, getIntent() is still the
        // shortcut's, and replaying it would request (and start) a second capture.
        if (savedInstanceState == null) handleShortcutIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShortcutIntent(intent);
    }

    private void handleShortcutIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (action == null) return;

        switch (action) {
            case "com.miroir.START_STREAM":
                if (!isStreaming) requestCapturePermission();
                break;
            case "com.miroir.STOP_STREAM":
                if (isStreaming) stopStreaming();
                break;
            case "com.miroir.PRESET_PRESENTATION":
                applyPreset(Preset.PRESENTATION);
                if (!isStreaming) requestCapturePermission();
                break;
            case "com.miroir.PRESET_GAMING":
                applyPreset(Preset.GAMING);
                if (!isStreaming) requestCapturePermission();
                break;
            case "com.miroir.PRESET_DASHBOARD":
                applyPreset(Preset.DASHBOARD);
                if (!isStreaming) requestCapturePermission();
                break;
            case "com.miroir.PRESET_LOW_BANDWIDTH":
                applyPreset(Preset.LOW_BANDWIDTH);
                if (!isStreaming) requestCapturePermission();
                break;
        }
    }

    private void applyPreset(Preset preset) {
        setFps(preset.fps);
        seekBarQuality.setProgress(preset.quality);
        switchAudio.setChecked(preset.audio);
        switchKeepAwake.setChecked(preset.keepAwake);

        // The spinners live on the Advanced tab, and a Spinner that isn't laid out
        // (tab hidden) never fires onItemSelected, so the values are applied here
        // directly instead of relying on the listeners. All presets use stereo
        // 16-bit PCM; only the sample rate differs.
        maxWidthPref       = preset.maxW;
        maxHeightPref      = preset.maxH;
        selectedSampleRate = preset.sampleRate;
        selectedChannels   = 2;
        selectedEncoding   = AudioFormat.ENCODING_PCM_16BIT;
        settings.putInt(Settings.KEY_MAX_WIDTH, maxWidthPref);
        settings.putInt(Settings.KEY_MAX_HEIGHT, maxHeightPref);
        settings.putInt(Settings.KEY_AUDIO_SAMPLE_RATE, selectedSampleRate);
        settings.putInt(Settings.KEY_AUDIO_CHANNELS, selectedChannels);
        settings.putInt(Settings.KEY_AUDIO_ENCODING, selectedEncoding);
        MiroirService.setAudioSampleRate(selectedSampleRate);
        MiroirService.setAudioChannels(selectedChannels);
        MiroirService.setAudioEncoding(selectedEncoding);
        spinnerResolution.setSelection(indexOfResolution(maxWidthPref, maxHeightPref, 1));
        spinnerSampleRate.setSelection(indexOf(SAMPLE_RATES, selectedSampleRate, 2));
        spinnerChannels.setSelection(1);
        spinnerEncoding.setSelection(0);
    }

    private void bindViewsAndListeners() {
        tvStatus          = findViewById(R.id.tv_status);
        tvUrl             = findViewById(R.id.tv_url);
        tvUrlLabel        = findViewById(R.id.tv_url_label);
        tvUrlHint         = findViewById(R.id.tv_url_hint);
        tvQuality         = findViewById(R.id.tv_quality);
        tvFpsLabel        = findViewById(R.id.tv_fps_label);
        btnToggle         = findViewById(R.id.btn_toggle);
        seekBarQuality    = findViewById(R.id.seekbar_quality);
        switchAudio       = findViewById(R.id.switch_audio);
        switchAutoRestart = findViewById(R.id.switch_auto_restart);
        spinnerSampleRate = findViewById(R.id.spinner_sample_rate);
        spinnerChannels   = findViewById(R.id.spinner_channels);
        spinnerEncoding   = findViewById(R.id.spinner_encoding);
        editPort          = findViewById(R.id.edit_port);
        btnFps5           = findViewById(R.id.btn_fps_5);
        btnFps10          = findViewById(R.id.btn_fps_10);
        btnFps15          = findViewById(R.id.btn_fps_15);
        btnFps24          = findViewById(R.id.btn_fps_24);
        btnFps30          = findViewById(R.id.btn_fps_30);
        btnFps60          = findViewById(R.id.btn_fps_60);
        spinnerAuthMode        = findViewById(R.id.spinner_auth_mode);
        spinnerAuthModeSimple = findViewById(R.id.spinner_auth_mode_simple);
        btnIpDropdown         = findViewById(R.id.btn_ip_dropdown);
        layoutPinRow          = findViewById(R.id.layout_pin_row);
        layoutPinRowSimple    = findViewById(R.id.layout_pin_row_simple);
        layoutBasicRow        = findViewById(R.id.layout_basic_row);
        layoutBasicRowSimple  = findViewById(R.id.layout_basic_row_simple);
        tvPin                 = findViewById(R.id.tv_pin);
        tvPinSimple           = findViewById(R.id.tv_pin_simple);
        btnQrCode             = findViewById(R.id.btn_qr_code);
        btnPinRegen           = findViewById(R.id.btn_pin_regen);
        btnPinRegenSimple     = findViewById(R.id.btn_pin_regen_simple);
        btnBasicRegen         = findViewById(R.id.btn_basic_regen);
        btnBasicRegenSimple   = findViewById(R.id.btn_basic_regen_simple);
        editBasicUser         = findViewById(R.id.edit_basic_user);
        editBasicUserSimple   = findViewById(R.id.edit_basic_user_simple);
        editBasicPass         = findViewById(R.id.edit_basic_pass);
        editBasicPassSimple   = findViewById(R.id.edit_basic_pass_simple);
        switchHttps            = findViewById(R.id.switch_https);
        switchKeepAwake    = findViewById(R.id.switch_keep_awake);
        btnTabSimple       = findViewById(R.id.btn_tab_simple);
        btnTabAdvanced     = findViewById(R.id.btn_tab_advanced);
        layoutSimple       = findViewById(R.id.layout_simple);
        layoutAdvanced     = findViewById(R.id.layout_advanced);
        btnPresetPres      = findViewById(R.id.btn_preset_presentation);
        btnPresetGaming    = findViewById(R.id.btn_preset_gaming);
        btnPresetDashboard = findViewById(R.id.btn_preset_dashboard);
        btnPresetLowBW     = findViewById(R.id.btn_preset_low_bandwidth);
        spinnerResolution  = findViewById(R.id.spinner_resolution);

        setupQuality();
        setupFps();
        setupAudio();
        setupSpinners();
        setupResolution();
        setupPort();
        setupAutoRestart();
        setupAuth();
        setupHttps();
        setupKeepAwake();
        setupIps();

        // Tab switching
        btnTabSimple.setOnClickListener(v -> {
            layoutSimple.setVisibility(View.VISIBLE);
            layoutAdvanced.setVisibility(View.GONE);
            btnTabSimple.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.colorPrimary)));
            btnTabSimple.setTextColor(Color.WHITE);
            btnTabAdvanced.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#1e1e2e")));
            btnTabAdvanced.setTextColor(Color.parseColor("#e2e2f0"));
        });
        btnTabAdvanced.setOnClickListener(v -> {
            layoutSimple.setVisibility(View.GONE);
            layoutAdvanced.setVisibility(View.VISIBLE);
            btnTabAdvanced.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.colorPrimary)));
            btnTabAdvanced.setTextColor(Color.WHITE);
            btnTabSimple.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#1e1e2e")));
            btnTabSimple.setTextColor(Color.parseColor("#e2e2f0"));
        });

        // Preset buttons
        btnPresetPres.setOnClickListener(v -> applyPreset(Preset.PRESENTATION));
        btnPresetGaming.setOnClickListener(v -> applyPreset(Preset.GAMING));
        btnPresetDashboard.setOnClickListener(v -> applyPreset(Preset.DASHBOARD));
        btnPresetLowBW.setOnClickListener(v -> applyPreset(Preset.LOW_BANDWIDTH));

        btnToggle.setOnClickListener(v -> { if (isStreaming) stopStreaming(); else requestCapturePermission(); });
        tvUrl.setOnClickListener(v -> shareUrl());
        tvUrl.setOnLongClickListener(v -> { openInBrowser(); return true; });
        btnQrCode.setOnClickListener(v -> showQrCode());
    }

    private void setupQuality() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            seekBarQuality.setMin(10);
        }
        seekBarQuality.setMax(100);
        int savedQuality = settings.getInt(Settings.KEY_QUALITY, 70);
        seekBarQuality.setProgress(savedQuality);
        tvQuality.setText(savedQuality + "%");
        seekBarQuality.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean f) {
                int clamped = Math.max(10, p);
                tvQuality.setText(clamped + "%");
                MiroirService.setJpegQuality(clamped);
                settings.putInt(Settings.KEY_QUALITY, clamped);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
    }

    private void setupFps() {
        View.OnClickListener click = v -> {
            if      (v == btnFps5)  setFps(5);
            else if (v == btnFps10) setFps(10);
            else if (v == btnFps15) setFps(15);
            else if (v == btnFps24) setFps(24);
            else if (v == btnFps30) setFps(30);
            else if (v == btnFps60) setFps(60);
        };
        for (Button b : new Button[]{btnFps5, btnFps10, btnFps15, btnFps24, btnFps30, btnFps60})
            b.setOnClickListener(click);
        setFps(settings.getInt(Settings.KEY_FPS, 24));
    }

    private void setFps(int fps) {
        selectedFps = fps;
        MiroirService.setTargetFps(fps);
        settings.putInt(Settings.KEY_FPS, fps);
        tvFpsLabel.setText("FPS: " + fps);
        int active   = getColor(R.color.colorPrimary);
        int inactive = getColor(R.color.btnInactive);
        btnFps5.setBackgroundColor(fps == 5   ? active : inactive);
        btnFps10.setBackgroundColor(fps == 10 ? active : inactive);
        btnFps15.setBackgroundColor(fps == 15 ? active : inactive);
        btnFps24.setBackgroundColor(fps == 24 ? active : inactive);
        btnFps30.setBackgroundColor(fps == 30 ? active : inactive);
        btnFps60.setBackgroundColor(fps == 60 ? active : inactive);
    }

    private void setupAudio() {
        audioEnabled = settings.getBoolean(Settings.KEY_AUDIO_ENABLED, true);
        switchAudio.setChecked(audioEnabled);
        MiroirService.setAudioEnabled(audioEnabled);
        switchAudio.setOnCheckedChangeListener((btn, checked) -> {
            audioEnabled = checked;
            MiroirService.setAudioEnabled(checked);
            settings.putBoolean(Settings.KEY_AUDIO_ENABLED, checked);
        });
    }

    private void setupHttps() {
        // Always starts on plain HTTP: HTTPS mode depends on the device's AndroidKeyStore/
        // Keymint TLS support, which varies enough across OEMs and Android versions that
        // it isn't safe to silently carry an "on" choice into a new session. Not read
        // from or written to settings, so it's opt-in fresh every time the app opens.
        httpsEnabled = false;
        switchHttps.setChecked(false);
        MiroirService.setHttpsEnabled(false);
        switchHttps.setOnCheckedChangeListener((btn, checked) -> {
            httpsEnabled = checked;
            MiroirService.setHttpsEnabled(checked);
        });
    }

    private void setupKeepAwake() {
        keepAwake = settings.getBoolean(Settings.KEY_KEEP_AWAKE, true);
        switchKeepAwake.setChecked(keepAwake);
        switchKeepAwake.setOnCheckedChangeListener((btn, checked) -> {
            keepAwake = checked;
            settings.putBoolean(Settings.KEY_KEEP_AWAKE, checked);
        });
    }

    private void setupIps() {
        // Interfaces come and go (Wi-Fi toggles, hotspot on/off), so list them when
        // the menu is opened rather than once at startup.
        btnIpDropdown.setOnClickListener(v -> {
            List<String> ips = getAllLocalIps();
            if (ips.isEmpty()) {
                Toast.makeText(this, "No network address found", Toast.LENGTH_SHORT).show();
                return;
            }
            PopupMenu popup = new PopupMenu(this, v);
            for (int i = 0; i < ips.size(); i++) {
                String url = buildUrl(ips.get(i));
                popup.getMenu().add(0, i, i, url.equals(currentUrl) ? url + " (current)" : url);
            }
            popup.setOnMenuItemClickListener(item -> {
                updateUrlDisplay(ips.get(item.getItemId()));
                return true;
            });
            popup.show();
        });
    }

    private static boolean isVirtualInterface(String name) {
        return name.contains("tun") || name.contains("tap") || name.contains("vpn")
            || name.contains("ppp") || name.contains("docker") || name.contains("veth")
            || name.equals("lo") || name.startsWith("lo:");
    }

    /** IPv4 addresses of all physical interfaces, Wi-Fi first, then wired/cellular, then the rest. */
    private List<String> getAllLocalIps() {
        List<String> wifi = new ArrayList<>(), wired = new ArrayList<>(), other = new ArrayList<>();
        try {
            for (NetworkInterface iface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                String name = iface.getName().toLowerCase(Locale.ROOT);
                if (isVirtualInterface(name)) continue;
                List<String> bucket = (name.startsWith("wlan") || name.startsWith("wifi")) ? wifi
                    : (name.startsWith("eth") || name.startsWith("enp")
                       || name.startsWith("rmnet") || name.startsWith("ccmni")) ? wired : other;
                for (InetAddress addr : Collections.list(iface.getInetAddresses())) {
                    String host = addr.getHostAddress();
                    if (addr.isLoopbackAddress() || host == null || host.contains(":")) continue;
                    bucket.add(host);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "IP error", e);
        }
        List<String> ips = new ArrayList<>(wifi);
        for (String ip : wired) if (!ips.contains(ip)) ips.add(ip);
        for (String ip : other) if (!ips.contains(ip)) ips.add(ip);
        return ips;
    }

    private String getLocalIpAddress() {
        List<String> ips = getAllLocalIps();
        return ips.isEmpty() ? "0.0.0.0" : ips.get(0);
    }

    private String buildUrl(String ip) {
        String url = (httpsEnabled ? "https://" : "http://") + ip + ":" + selectedPort;
        if (authMode == MiroirService.AuthMode.PIN) url += "/?pin=" + currentPin;
        return url;
    }

    private void updateUrlDisplay(String ip) {
        currentUrl = buildUrl(ip);
        tvUrl.setText(currentUrl);
        tvUrl.setVisibility(View.VISIBLE);
        tvUrlLabel.setVisibility(View.VISIBLE);
        tvUrlHint.setVisibility(View.VISIBLE);
        // With a VPN up, Android only accepts this app's traffic through the tunnel,
        // so viewers on the local network can't connect at all (looks like a hang).
        tvUrlHint.setText(isVpnActive()
            ? "A VPN is active: other devices can't reach the stream unless Miroir is excluded in your VPN app"
            : "Tap to share  /  Long-press to open in browser");
        tvUrlHint.setTextColor(getColor(isVpnActive() ? R.color.red : R.color.hint));
        btnQrCode.setVisibility(View.VISIBLE);
        btnIpDropdown.setVisibility(View.VISIBLE);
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

    private void showQrCode() {
        if (currentUrl == null || currentUrl.isEmpty()) return;
        try {
            BitMatrix matrix = new QRCodeWriter().encode(currentUrl, BarcodeFormat.QR_CODE, 400, 400);
            int width = matrix.getWidth(), height = matrix.getHeight();
            int[] pixels = new int[width * height];
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    pixels[y * width + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);

            ImageView imageView = new ImageView(this);
            imageView.setImageBitmap(bitmap);
            imageView.setPadding(40, 20, 40, 20);
            new AlertDialog.Builder(this)
                .setTitle("QR Code")
                .setView(imageView)
                .setPositiveButton("Share", (d, w) -> shareQrCode(bitmap))
                .setNegativeButton("Close", null)
                .show();
        } catch (Exception e) {
            Log.e(TAG, "QR code generation failed", e);
            Toast.makeText(this, "Failed to generate QR code", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareQrCode(Bitmap bitmap) {
        try {
            // Fixed name so repeated shares overwrite one file instead of piling up in the cache
            File file = new File(getCacheDir(), "miroir_qr.png");
            try (FileOutputStream fos = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent shareIntent = new Intent(Intent.ACTION_SEND)
                .setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(shareIntent, "Share QR Code"));
        } catch (Exception e) {
            Toast.makeText(this, "Failed to share QR code", Toast.LENGTH_SHORT).show();
        }
    }

    private void setupSpinners() {

        String[] srLabels = {"16 kHz (low bandwidth)", "22 kHz (FM quality)",
                             "44.1 kHz (CD quality)",  "48 kHz (studio)"};
        int[]    srValues = SAMPLE_RATES;

        ArrayAdapter<String> srAdapter = new ArrayAdapter<>(this,
            android.R.layout.simple_spinner_item, srLabels);
        srAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerSampleRate.setAdapter(srAdapter);
        selectedSampleRate = settings.getInt(Settings.KEY_AUDIO_SAMPLE_RATE, 44100);
        spinnerSampleRate.setSelection(indexOf(srValues, selectedSampleRate, 2));
        MiroirService.setAudioSampleRate(selectedSampleRate);
        spinnerSampleRate.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                selectedSampleRate = srValues[pos];
                MiroirService.setAudioSampleRate(selectedSampleRate);
                settings.putInt(Settings.KEY_AUDIO_SAMPLE_RATE, selectedSampleRate);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });

        String[] chLabels = {"Mono", "Stereo"};
        int[]    chValues = {1, 2};

        ArrayAdapter<String> chAdapter = new ArrayAdapter<>(this,
            android.R.layout.simple_spinner_item, chLabels);
        chAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerChannels.setAdapter(chAdapter);
        selectedChannels = settings.getInt(Settings.KEY_AUDIO_CHANNELS, 2);
        spinnerChannels.setSelection(indexOf(chValues, selectedChannels, 1));
        MiroirService.setAudioChannels(selectedChannels);
        spinnerChannels.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                selectedChannels = chValues[pos];
                MiroirService.setAudioChannels(selectedChannels);
                settings.putInt(Settings.KEY_AUDIO_CHANNELS, selectedChannels);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });

        String[] encLabels = {"PCM 16-bit (standard)", "PCM 8-bit (small)", "PCM Float (high quality)"};
        int[]    encValues = {
            AudioFormat.ENCODING_PCM_16BIT,
            AudioFormat.ENCODING_PCM_8BIT,
            AudioFormat.ENCODING_PCM_FLOAT
        };

        ArrayAdapter<String> encAdapter = new ArrayAdapter<>(this,
            android.R.layout.simple_spinner_item, encLabels);
        encAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerEncoding.setAdapter(encAdapter);
        selectedEncoding = settings.getInt(Settings.KEY_AUDIO_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        spinnerEncoding.setSelection(indexOf(encValues, selectedEncoding, 0));
        MiroirService.setAudioEncoding(selectedEncoding);
        spinnerEncoding.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                selectedEncoding = encValues[pos];
                MiroirService.setAudioEncoding(selectedEncoding);
                settings.putInt(Settings.KEY_AUDIO_ENCODING, selectedEncoding);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private static int indexOf(int[] values, int target, int fallback) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == target) return i;
        }
        return fallback;
    }

    private void setupResolution() {
        String[] resLabels = new String[RESOLUTIONS.length];
        for (int i = 0; i < RESOLUTIONS.length; i++) {
            resLabels[i] = RESOLUTIONS[i][0] + "x" + RESOLUTIONS[i][1] + " (" + RESOLUTIONS[i][1] + "p)";
        }
        ArrayAdapter<String> resAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, resLabels);
        resAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerResolution.setAdapter(resAdapter);

        maxWidthPref  = settings.getInt(Settings.KEY_MAX_WIDTH, 1280);
        maxHeightPref = settings.getInt(Settings.KEY_MAX_HEIGHT, 720);
        spinnerResolution.setSelection(indexOfResolution(maxWidthPref, maxHeightPref, 1));

        spinnerResolution.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                maxWidthPref  = RESOLUTIONS[pos][0];
                maxHeightPref = RESOLUTIONS[pos][1];
                settings.putInt(Settings.KEY_MAX_WIDTH, maxWidthPref);
                settings.putInt(Settings.KEY_MAX_HEIGHT, maxHeightPref);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
    }

    private static int indexOfResolution(int w, int h, int fallback) {
        for (int i = 0; i < RESOLUTIONS.length; i++) {
            if (RESOLUTIONS[i][0] == w && RESOLUTIONS[i][1] == h) return i;
        }
        return fallback;
    }

    private void setupPort() {
        selectedPort = settings.getInt(Settings.KEY_PORT, DEFAULT_PORT);
        editPort.setText(String.valueOf(selectedPort));
        editPort.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) validateAndApplyPort();
        });
        editPort.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                validateAndApplyPort();
                editPort.clearFocus();
            }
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
    }

    /** The Simple and Advanced tabs each have their own copy of the auth controls;
     *  both sets drive the same state and are kept in sync. */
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

        String[] labels = {"None", "PIN", "Basic Auth"};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
            android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        AdapterView.OnItemSelectedListener modeListener = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                authMode = indexToAuthMode(pos);
                settings.putString(Settings.KEY_AUTH_MODE, authMode.name());
                refreshAuthViews();
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        };
        for (Spinner sp : new Spinner[]{spinnerAuthMode, spinnerAuthModeSimple}) {
            sp.setAdapter(adapter);
            sp.setSelection(authModeToIndex(authMode));
            sp.setOnItemSelectedListener(modeListener);
        }
        refreshAuthViews();

        View.OnClickListener regenPin = v -> {
            currentPin = generatePin();
            settings.putString(Settings.KEY_PIN, currentPin);
            refreshAuthViews();
        };
        btnPinRegen.setOnClickListener(regenPin);
        btnPinRegenSimple.setOnClickListener(regenPin);

        View.OnClickListener regenPass = v -> {
            basicPass = generatePassword();
            settings.putString(Settings.KEY_BASIC_PASS, basicPass);
            refreshAuthViews();
        };
        btnBasicRegen.setOnClickListener(regenPass);
        btnBasicRegenSimple.setOnClickListener(regenPass);

        for (EditText et : new EditText[]{editBasicUser, editBasicUserSimple}) {
            et.setOnFocusChangeListener((v, hasFocus) -> {
                if (!hasFocus) {
                    basicUser = et.getText().toString();
                    settings.putString(Settings.KEY_BASIC_USER, basicUser);
                    refreshAuthViews();
                }
            });
        }
        for (EditText et : new EditText[]{editBasicPass, editBasicPassSimple}) {
            et.setOnFocusChangeListener((v, hasFocus) -> {
                if (!hasFocus) {
                    basicPass = et.getText().toString();
                    settings.putString(Settings.KEY_BASIC_PASS, basicPass);
                    refreshAuthViews();
                }
            });
        }
    }

    /** Copy the current auth state into both tabs' controls. */
    private void refreshAuthViews() {
        int idx = authModeToIndex(authMode);
        if (spinnerAuthMode.getSelectedItemPosition() != idx)       spinnerAuthMode.setSelection(idx);
        if (spinnerAuthModeSimple.getSelectedItemPosition() != idx) spinnerAuthModeSimple.setSelection(idx);
        int pinVis   = authMode == MiroirService.AuthMode.PIN   ? View.VISIBLE : View.GONE;
        int basicVis = authMode == MiroirService.AuthMode.BASIC ? View.VISIBLE : View.GONE;
        layoutPinRow.setVisibility(pinVis);
        layoutPinRowSimple.setVisibility(pinVis);
        layoutBasicRow.setVisibility(basicVis);
        layoutBasicRowSimple.setVisibility(basicVis);
        tvPin.setText(currentPin);
        tvPinSimple.setText(currentPin);
        setIfChanged(editBasicUser, basicUser);
        setIfChanged(editBasicUserSimple, basicUser);
        setIfChanged(editBasicPass, basicPass);
        setIfChanged(editBasicPassSimple, basicPass);
    }

    private static void setIfChanged(EditText et, String value) {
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
                Toast.makeText(this, "Port must be between 1 and 65535", Toast.LENGTH_SHORT).show();
                editPort.setText(String.valueOf(selectedPort));
            } else {
                selectedPort = port;
                settings.putInt(Settings.KEY_PORT, selectedPort);
            }
        } catch (NumberFormatException e) {
            editPort.setText(String.valueOf(selectedPort));
        }
    }

    private void shareUrl() {
        if (currentUrl.isEmpty()) return;
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, "Watch my screen live: " + currentUrl);
        share.putExtra(Intent.EXTRA_SUBJECT, "Live screen stream");
        startActivity(Intent.createChooser(share, "Share stream URL"));
    }

    private void openInBrowser() {
        if (currentUrl.isEmpty()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)));
        } catch (Exception e) {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Stream URL", currentUrl));
            Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestCapturePermission() {
        validateAndApplyPort();
        // Focus-loss listeners save the credentials, but tapping Start doesn't take
        // focus away from an EditText, so commit whatever is being typed right now.
        View focused = getCurrentFocus();
        if (focused instanceof EditText) focused.clearFocus();
        if (audioEnabled && ActivityCompat.checkSelfPermission(this,
                android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO);
        } else {
            launchCapturePermission();
        }
    }

    private void launchCapturePermission() {
        MediaProjectionManager mpm =
            (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projectionLauncher.launch(mpm.createScreenCaptureIntent());
    }

    private void startStreamingService(int resultCode, Intent data) {
        Intent svc = new Intent(this, MiroirService.class);
        svc.setAction(MiroirService.ACTION_START);
        svc.putExtra(MiroirService.EXTRA_RESULT_CODE, resultCode);
        svc.putExtra(MiroirService.EXTRA_DATA, data);
        svc.putExtra(MiroirService.EXTRA_PORT, selectedPort);
        svc.putExtra(MiroirService.EXTRA_QUALITY, seekBarQuality.getProgress());
        svc.putExtra(MiroirService.EXTRA_FPS, selectedFps);
        svc.putExtra(MiroirService.EXTRA_AUDIO, audioEnabled);
        svc.putExtra(MiroirService.EXTRA_HTTPS, httpsEnabled);
        svc.putExtra(MiroirService.EXTRA_KEEP_AWAKE, keepAwake);
        svc.putExtra(MiroirService.EXTRA_AUDIO_SR, selectedSampleRate);
        svc.putExtra(MiroirService.EXTRA_AUDIO_CH, selectedChannels);
        svc.putExtra(MiroirService.EXTRA_AUDIO_ENC, selectedEncoding);
        svc.putExtra(MiroirService.EXTRA_MAX_WIDTH, maxWidthPref);
        svc.putExtra(MiroirService.EXTRA_MAX_HEIGHT, maxHeightPref);
        svc.putExtra(MiroirService.EXTRA_AUTH_MODE, authMode.name());
        svc.putExtra(MiroirService.EXTRA_PIN, currentPin);
        svc.putExtra(MiroirService.EXTRA_BASIC_USER, basicUser);
        svc.putExtra(MiroirService.EXTRA_BASIC_PASS, basicPass);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
        else startService(svc);
        isStreaming = true;
        updateStatusRunning();
    }

    private void stopStreaming() {
        Intent svc = new Intent(this, MiroirService.class);
        svc.setAction(MiroirService.ACTION_STOP);
        startService(svc);
        isStreaming = false;
        updateStatusStopped();
    }

    private void updateStatusRunning() {
        tvStatus.setText("● LIVE");
        tvStatus.setTextColor(getColor(R.color.green));
        btnToggle.setText("Stop Streaming");
        btnToggle.setBackgroundColor(getColor(R.color.red));
        updateUrlDisplay(getLocalIpAddress());
        setOptionsEnabled(false);
        if (keepAwake) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void updateStatusStopped() {
        tvStatus.setText("○ STOPPED");
        tvStatus.setTextColor(getColor(R.color.gray));
        btnToggle.setText("Start Streaming");
        btnToggle.setBackgroundColor(getColor(R.color.colorPrimary));
        tvUrl.setVisibility(View.GONE);
        tvUrlLabel.setVisibility(View.GONE);
        tvUrlHint.setVisibility(View.GONE);
        btnIpDropdown.setVisibility(View.GONE);
        btnQrCode.setVisibility(View.GONE);
        currentUrl = "";
        setOptionsEnabled(true);
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void setOptionsEnabled(boolean on) {
        for (Button b : new Button[]{btnFps5, btnFps10, btnFps15, btnFps24, btnFps30, btnFps60})
            b.setEnabled(on);
        switchAudio.setEnabled(on);
        switchHttps.setEnabled(on);
        switchKeepAwake.setEnabled(on);
        spinnerSampleRate.setEnabled(on);
        spinnerChannels.setEnabled(on);
        spinnerEncoding.setEnabled(on);
        editPort.setEnabled(on);
        switchAutoRestart.setEnabled(on);
        spinnerAuthMode.setEnabled(on);
        spinnerAuthModeSimple.setEnabled(on);
        spinnerResolution.setEnabled(on);
        btnPinRegen.setEnabled(on);
        btnPinRegenSimple.setEnabled(on);
        btnBasicRegen.setEnabled(on);
        btnBasicRegenSimple.setEnabled(on);
        editBasicUserSimple.setEnabled(on);
        editBasicPassSimple.setEnabled(on);
        for (Button b : new Button[]{btnPresetPres, btnPresetGaming, btnPresetDashboard, btnPresetLowBW})
            b.setEnabled(on);
        editBasicUser.setEnabled(on);
        editBasicPass.setEnabled(on);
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
            .setPositiveButton("Dismiss", null)
            .setNegativeButton("Copy", (d, w) -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("Miroir error", copyText));
                Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show();
            })
            .setNeutralButton("Stop Stream", (d, w) -> { if (isStreaming) stopStreaming(); })
            .show();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // activity_main.xml has no orientation-specific variant, so there's nothing to
        // re-inflate here. Re-inflating on every rotation used to cause a visibly
        // double-rendered frame on lower-end devices, and could swallow the tap that was
        // meant to reach the "Start Streaming" button.
    }

    @Override
    protected void onResume() {
        super.onResume();
        isResumed = true;
        if (pendingAutoRestart) {
            pendingAutoRestart = false;
            if (!isStreaming) requestCapturePermission();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        isResumed = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // Deliberately doesn't stop the stream: leaving the app (back, swipe away) is
        // the normal way to go show something else. Stop from the app or notification.
        try { unregisterReceiver(stoppedReceiver); } catch (Exception ignored) {}
    }
}
