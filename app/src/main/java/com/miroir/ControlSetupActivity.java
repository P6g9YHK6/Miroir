package com.miroir;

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

/** Sets up remote control through wireless debugging. Nothing happens before the first step is accepted. */
public class ControlSetupActivity extends AppCompatActivity {

    private com.miroir.Settings settings;
    private View steps, paired;
    private Button accept;
    private TextView status;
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
        steps  = findViewById(R.id.setup_steps);
        paired = findViewById(R.id.setup_paired);
        accept = findViewById(R.id.btn_setup_accept);
        status = findViewById(R.id.tv_setup_status);
        auto   = findViewById(R.id.switch_setup_auto);
        ((TextView) findViewById(R.id.tv_setup_step1)).setText(getString(R.string.setup_step, 1, getString(R.string.setup_developer)));
        ((TextView) findViewById(R.id.tv_setup_step2)).setText(getString(R.string.setup_step, 2, getString(R.string.setup_title)));
        ((TextView) findViewById(R.id.tv_setup_step3)).setText(getString(R.string.setup_step, 3, getString(R.string.setup_step3)));
        accept.setOnClickListener(v -> { settings.putBoolean(com.miroir.Settings.KEY_WIRELESS_ACCEPTED, true); refresh(); });
        findViewById(R.id.btn_setup_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_setup_about).setOnClickListener(v -> open(Settings.ACTION_DEVICE_INFO_SETTINGS));
        findViewById(R.id.btn_setup_developer).setOnClickListener(v -> openDeveloper());
        findViewById(R.id.btn_setup_pair).setOnClickListener(v -> {
            if (NotificationManagerCompat.from(this).areNotificationsEnabled()) startPairing();
            else if (android.os.Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS);
            else needNotifications();
        });
        auto.setOnClickListener(v -> setAuto(auto.isChecked()));
        findViewById(R.id.btn_setup_remove).setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle(R.string.setup_remove)
            .setMessage(R.string.setup_remove_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.remove, (d, w) -> {
                settings.putBoolean(com.miroir.Settings.KEY_WIRELESS_AUTO, false);
                settings.putBoolean(com.miroir.Settings.KEY_WIRELESS_ACCEPTED, false);
                WirelessDebugging.remove(this, this::finish);
            }).show());
    }

    @Override protected void onResume() {
        super.onResume();
        // Connects while this screen is open, as a test that it works
        WirelessDebugging.hold(this, this);
        poll.run();
    }

    @Override protected void onPause() {
        main.removeCallbacks(poll);
        WirelessDebugging.release(this);
        super.onPause();
    }

    private void refresh() {
        WirelessDebugging.State s = WirelessDebugging.state(this);
        boolean isPaired = WirelessDebugging.isSetUp(this);
        boolean accepted = isPaired || settings.getBoolean(com.miroir.Settings.KEY_WIRELESS_ACCEPTED, false);
        accept.setVisibility(accepted ? View.GONE : View.VISIBLE);
        steps.setVisibility(accepted ? View.VISIBLE : View.GONE);
        paired.setVisibility(isPaired ? View.VISIBLE : View.GONE);
        status.setText(label(s, true));
        auto.setEnabled(s == WirelessDebugging.State.ON || auto.isChecked());
        auto.setChecked(settings.getBoolean(com.miroir.Settings.KEY_WIRELESS_AUTO, false));
    }

    /** {@code testing} is true on this screen, which connects by itself. */
    static int label(WirelessDebugging.State s, boolean testing) {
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
        if (openDeveloper()) PairingService.start(this);
    }

    private void needNotifications() {
        Toast.makeText(this, R.string.pair_need_notifications, Toast.LENGTH_LONG).show();
    }

    /** Straight to the wireless debugging row where Android's settings support it. */
    private boolean openDeveloper() {
        if (Settings.Global.getInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 0) {
            Toast.makeText(this, R.string.setup_developer_first, Toast.LENGTH_LONG).show();
            return false;
        }
        start(MainActivity.highlight(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), "toggle_adb_wireless"));
        return true;
    }

    private void open(String action) { start(new Intent(action)); }

    private void start(Intent i) {
        try { startActivity(i); } catch (Exception e) { Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show(); }
    }
}
