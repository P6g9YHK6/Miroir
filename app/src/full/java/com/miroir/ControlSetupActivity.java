package com.miroir;

import com.miroir.control.WirelessDebugging;
import com.miroir.core.RemoteControl;
import android.Manifest;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.app.NotificationManagerCompat;

import io.github.muntashirakon.adb.android.AdbMdns;

/** Sets up remote control through wireless debugging. Nothing happens before the first step is accepted. */
public class ControlSetupActivity extends AppCompatActivity {

    private com.miroir.Settings settings;
    private View steps, paired, unpair, about, developerButton, pairButton;
    private Button accept;
    private TextView status, step1, step2, step3, done1, done2, done3;
    private AdbMdns search;
    private volatile boolean found;
    private SwitchCompat auto;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override public void run() { refresh(); main.postDelayed(this, 700); }
    };
    private final ActivityResultLauncher<String> askNotifications =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), ok -> { if (ok) startPairing(); else needNotifications(); });

    @Override
    protected void onCreate(Bundle state) {
        settings = new com.miroir.Settings(this);
        MainActivity.prepareWindow(this, settings);
        super.onCreate(state);
        setContentView(R.layout.activity_control_setup);
        MainActivity.padForBars(this);
        // Lines as wide as an unfolded phone or a tablet are hard to read. A resize recreates this screen.
        View page = findViewById(R.id.setup_page);
        int side = Math.round((getResources().getConfiguration().screenWidthDp - 600) / 2f * getResources().getDisplayMetrics().density);
        if (side > page.getPaddingLeft()) page.setPadding(side, page.getPaddingTop(), side, page.getPaddingBottom());
        steps  = findViewById(R.id.setup_steps);
        paired = findViewById(R.id.setup_paired);
        unpair = findViewById(R.id.setup_unpair);
        accept = findViewById(R.id.btn_setup_accept);
        status = findViewById(R.id.tv_setup_status);
        step1  = findViewById(R.id.tv_setup_step1_text);
        done1  = findViewById(R.id.tv_setup_step1_done);
        done2  = findViewById(R.id.tv_setup_step2_done);
        done3  = findViewById(R.id.tv_setup_step3_done);
        step3  = findViewById(R.id.tv_setup_step3_text);
        pairButton = findViewById(R.id.btn_setup_pair);
        step2  = findViewById(R.id.tv_setup_step2_text);
        about  = findViewById(R.id.btn_setup_about);
        developerButton = findViewById(R.id.btn_setup_developer);
        auto   = findViewById(R.id.switch_setup_auto);
        ((TextView) findViewById(R.id.tv_setup_step1)).setText(getString(R.string.setup_step, 1, getString(R.string.setup_developer)));
        ((TextView) findViewById(R.id.tv_setup_step2)).setText(getString(R.string.setup_step, 2, getString(R.string.setup_title)));
        ((TextView) findViewById(R.id.tv_setup_step3)).setText(getString(R.string.setup_step, 3, getString(R.string.setup_step3)));
        accept.setOnClickListener(v -> { settings.putBoolean(com.miroir.Settings.KEY_WIRELESS_ACCEPTED, true); refresh(); });
        findViewById(R.id.btn_setup_back).setOnClickListener(v -> finish());
        about.setOnClickListener(v -> open(Settings.ACTION_DEVICE_INFO_SETTINGS));
        developerButton.setOnClickListener(v -> openDeveloper());
        pairButton.setOnClickListener(v -> {
            if (NotificationManagerCompat.from(this).areNotificationsEnabled()) startPairing();
            else if (android.os.Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS);
            else needNotifications();
        });
        auto.setOnClickListener(v -> setAuto(auto.isChecked()));
        findViewById(R.id.btn_setup_remove).setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle(R.string.setup_remove)
            .setMessage(R.string.setup_remove_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.setup_remove, (d, w) -> {
                settings.putBoolean(com.miroir.Settings.KEY_WIRELESS_AUTO, false);
                settings.putBoolean(com.miroir.Settings.KEY_WIRELESS_ACCEPTED, false);
                WirelessDebugging.remove(this, this::finish);
            }).show());
    }

    @Override protected void onResume() {
        super.onResume();
        // Connects while this screen is open, as a test that it works
        WirelessDebugging.hold(this, this);
        // Android 17 hides the setting, but the phone still announces it to the network
        found = false;
        if (WirelessDebugging.isSupported()) {
            search = new AdbMdns(getApplicationContext(), AdbMdns.SERVICE_TYPE_TLS_CONNECT, (host, port) -> found = port > 0);
            search.start();
        }
        poll.run();
    }

    @Override protected void onPause() {
        main.removeCallbacks(poll);
        WirelessDebugging.release(this);
        if (search != null) { search.stop(); search = null; }
        super.onPause();
    }

    private void refresh() {
        RemoteControl.Wireless s = WirelessDebugging.state(this);
        boolean isPaired = WirelessDebugging.isSetUp(this);
        boolean accepted = isPaired || settings.getBoolean(com.miroir.Settings.KEY_WIRELESS_ACCEPTED, false);
        accept.setVisibility(accepted ? View.GONE : View.VISIBLE);
        steps.setVisibility(accepted ? View.VISIBLE : View.GONE);
        paired.setVisibility(isPaired ? View.VISIBLE : View.GONE);
        unpair.setVisibility(isPaired ? View.VISIBLE : View.GONE);
        status.setText(label(s, true));
        status.setTextColor(MainActivity.themeColor(this, color(s)));
        boolean wireless = found || WirelessDebugging.isDebuggingOn(this);
        boolean developer = wireless || developerOptionsOn();
        boolean needsPairing = !isPaired || s == RemoteControl.Wireless.PAIRING_LOST;
        showStep(step1, done1, developer, R.string.control_on);
        showStep(step2, done2, wireless, R.string.control_on);
        showStep(step3, done3, !needsPairing, R.string.setup_paired);
        developerButton.setVisibility(wireless ? View.GONE : View.VISIBLE);
        pairButton.setVisibility(needsPairing ? View.VISIBLE : View.GONE);
        about.setVisibility(developer ? View.GONE : View.VISIBLE);
        auto.setEnabled(s == RemoteControl.Wireless.ON || auto.isChecked());
        auto.setChecked(settings.getBoolean(com.miroir.Settings.KEY_WIRELESS_AUTO, false));
    }

    /** A finished step only shows its tick. */
    private void showStep(TextView how, TextView tick, boolean done, int doneText) {
        how.setVisibility(done ? View.GONE : View.VISIBLE);
        tick.setText(getString(R.string.setup_done, getString(doneText)));
        tick.setVisibility(done ? View.VISIBLE : View.GONE);
    }

    private static int color(RemoteControl.Wireless s) {
        switch (s) {
            case ON:            return R.attr.appGood;
            case DEBUGGING_OFF:
            case NOT_FOUND:
            case PAIRING_LOST:  return R.attr.appBad;
            default:            return R.attr.appText;
        }
    }

    /** {@code testing} is true on this screen, which connects by itself. */
    static int label(RemoteControl.Wireless s, boolean testing) {
        switch (s) {
            case NOT_SET_UP:    return R.string.wireless_not_set_up;
            case ON:            return testing ? R.string.wireless_works : R.string.control_on;
            case CONNECTING:    return R.string.wireless_connecting;
            case DEBUGGING_OFF: return R.string.wireless_debugging_off;
            case NOT_FOUND:     return R.string.wireless_not_found;
            case PAIRING_LOST:  return R.string.wireless_pairing_lost;
            default:            return testing ? R.string.wireless_connecting : R.string.wireless_ready;
        }
    }

    private void setAuto(boolean on) {
        settings.putBoolean(com.miroir.Settings.KEY_WIRELESS_AUTO, on);
        if (on && !WirelessDebugging.canTurnOnDebugging(this)) {
            WirelessDebugging.allowTurnOn(this, () -> {
                if (!WirelessDebugging.canTurnOnDebugging(this)) {
                    settings.putBoolean(com.miroir.Settings.KEY_WIRELESS_AUTO, false);
                    Toast.makeText(this, R.string.wireless_not_found, Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private void startPairing() {
        openDeveloper();
        PairingService.start(this);
    }

    private void needNotifications() {
        Toast.makeText(this, R.string.pair_need_notifications, Toast.LENGTH_LONG).show();
    }

    /**
     * Straight to the wireless debugging row where Android's settings support it. If Developer
     * options are off, Android says so itself.
     */
    private void openDeveloper() {
        start(MainActivity.highlight(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), "toggle_adb_wireless"));
    }

    /** Only a yes can be trusted: Android 17 tells apps they're off when they aren't. */
    private boolean developerOptionsOn() {
        try {
            return Settings.Global.getInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0
                || Boolean.TRUE.equals(WirelessDebugging.isServiceRunning());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void open(String action) { start(new Intent(action)); }

    private void start(Intent i) {
        try { startActivity(i); } catch (Exception e) { Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show(); }
    }
}
