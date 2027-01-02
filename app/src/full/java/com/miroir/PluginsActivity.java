package com.miroir;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;

import com.miroir.pluginhost.PluginRepository;
import com.miroir.pluginhost.Plugins;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Plugins: allowed after a warning, then installed from repositories, updated
 * and uninstalled. Every change applies once Miroir starts again.
 */
public class PluginsActivity extends AppCompatActivity {
    /** Something changed since this process started: a restart applies it */
    private static volatile boolean changed;

    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SwitchCompat allow;
    private View allowed, restartCard, addOfficial;
    private LinearLayout installedList, availableList, repositoryList;
    /** Bumped on each refresh: an older fetch's answer is dropped */
    private int generation;

    @Override
    protected void onCreate(Bundle state) {
        Settings settings = new Settings(this);
        MainActivity.prepareWindow(this, settings);
        super.onCreate(state);
        setContentView(R.layout.activity_plugins);
        MainActivity.padForBars(this);
        View page = findViewById(R.id.plugins_page);
        int side = Math.round((getResources().getConfiguration().screenWidthDp - 600) / 2f * getResources().getDisplayMetrics().density);
        if (side > page.getPaddingLeft()) page.setPadding(side, page.getPaddingTop(), side, page.getPaddingBottom());
        findViewById(R.id.btn_plugins_back).setOnClickListener(v -> finish());
        allow = findViewById(R.id.switch_plugins);
        allowed = findViewById(R.id.plugins_allowed);
        restartCard = findViewById(R.id.plugins_restart_card);
        installedList = findViewById(R.id.plugins_installed_list);
        availableList = findViewById(R.id.plugins_available_list);
        repositoryList = findViewById(R.id.plugins_repository_list);
        findViewById(R.id.btn_plugins_restart).setOnClickListener(v -> restart());
        findViewById(R.id.btn_plugins_add_repository).setOnClickListener(v -> addRepository());
        addOfficial = findViewById(R.id.btn_plugins_add_official);
        // The address it adds is shown before anything is read from it
        addOfficial.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle(R.string.plugins_add_official_ask)
            .setMessage(getString(R.string.plugins_add_official_what, Plugins.OFFICIAL_REPOSITORY))
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                Plugins.addRepository(this, Plugins.OFFICIAL_REPOSITORY);
                refresh();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show());
        allow.setChecked(Plugins.enabled(this));
        allow.setOnCheckedChangeListener((b, on) -> {
            if (!on) {
                Plugins.enable(this, false);
                changed = true;
                refresh();
                return;
            }
            new AlertDialog.Builder(this)
                .setTitle(R.string.plugins_warning_title)
                .setMessage(R.string.plugins_warning)
                .setPositiveButton(R.string.plugins_allow_ok, (d, w) -> {
                    Plugins.enable(this, true);
                    changed = true;
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> allow.setChecked(Plugins.enabled(this)))
                .show();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        work.shutdownNow();
        super.onDestroy();
    }

    private void refresh() {
        int gen = ++generation;
        boolean on = Plugins.enabled(this);
        restartCard.setVisibility(changed ? View.VISIBLE : View.GONE);
        allowed.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) return;

        installedList.removeAllViews();
        List<Plugins.Installed> installed = Plugins.installed(this);
        if (installed.isEmpty()) installedList.addView(text(getString(R.string.plugins_none)));
        for (Plugins.Installed p : installed) {
            String error = Plugins.error(p.pluginId);
            String state = error != null ? getString(R.string.plugins_failed, p.versionName, error)
                : getString(Plugins.isLoaded(p.pluginId) ? R.string.plugins_by : R.string.plugins_pending, p.versionName, p.author);
            installedList.addView(row(p.name, state, getString(R.string.plugins_uninstall), v -> uninstall(p)));
        }

        repositoryList.removeAllViews();
        List<String> repos = Plugins.repositories(this);
        // Nothing is read from Miroir's repository until it's added here
        addOfficial.setVisibility(repos.contains(Plugins.OFFICIAL_REPOSITORY) ? View.GONE : View.VISIBLE);
        if (repos.isEmpty()) repositoryList.addView(text(getString(R.string.plugins_repositories_none)));
        for (String url : repos) {
            boolean official = url.equals(Plugins.OFFICIAL_REPOSITORY);
            repositoryList.addView(row(official ? getString(R.string.plugins_official) : url, official ? url : null,
                getString(R.string.plugins_remove), v -> {
                    Plugins.removeRepository(this, url);
                    refresh();
                }));
        }

        availableList.removeAllViews();
        if (repos.isEmpty()) {
            availableList.addView(text(getString(R.string.plugins_no_repository)));
            return;
        }
        availableList.addView(text(getString(R.string.plugins_looking)));
        work.execute(() -> {
            List<Object> found = new ArrayList<>();
            for (String url : repos) {
                try {
                    PluginRepository r = Plugins.fetch(this, url);
                    for (PluginRepository.Entry e : r.plugins) found.add(new Object[]{url, r.name, e});
                } catch (Exception e) {
                    found.add(getString(R.string.plugins_repository_failed, url, String.valueOf(e.getMessage())));
                }
            }
            main.post(() -> { if (gen == generation && !isFinishing()) showAvailable(found); });
        });
    }

    private void showAvailable(List<Object> found) {
        availableList.removeAllViews();
        int shown = 0;
        for (Object o : found) {
            if (o instanceof String) {
                availableList.addView(text((String) o));
                continue;
            }
            Object[] a = (Object[]) o;
            String url = (String) a[0], repoName = (String) a[1];
            PluginRepository.Entry e = (PluginRepository.Entry) a[2];
            Plugins.Installed mine = Plugins.installed(this, e.pluginId);
            if (mine != null && mine.versionCode >= e.versionCode) continue;
            String summary = getString(R.string.plugins_by, e.versionName, e.author)
                + (e.description.isEmpty() ? "" : "\n" + e.description)
                + (e.compatible() ? "" : "\n" + getString(R.string.plugins_newer_miroir));
            String action = !e.compatible() ? null : getString(mine != null ? R.string.plugins_update : R.string.plugins_install);
            availableList.addView(row(e.name, summary, action, v -> install(url, repoName, e)));
            shown++;
        }
        if (shown == 0 && found.isEmpty()) availableList.addView(text(getString(R.string.plugins_none_available)));
    }

    private void install(String url, String repoName, PluginRepository.Entry e) {
        new AlertDialog.Builder(this)
            .setMessage(getString(R.string.plugins_install_ask, e.name, repoName))
            .setPositiveButton(R.string.plugins_install, (d, w) -> {
                Toast.makeText(this, getString(R.string.plugins_installing, e.name), Toast.LENGTH_SHORT).show();
                work.execute(() -> {
                    String error = null;
                    try {
                        Plugins.install(this, url, e);
                    } catch (Exception ex) {
                        error = String.valueOf(ex.getMessage());
                    }
                    String failed = error;
                    main.post(() -> {
                        if (failed != null) {
                            Toast.makeText(this, getString(R.string.plugins_install_failed, e.name, failed), Toast.LENGTH_LONG).show();
                        } else {
                            changed = true;
                        }
                        if (!isFinishing()) refresh();
                    });
                });
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void uninstall(Plugins.Installed p) {
        new AlertDialog.Builder(this)
            .setMessage(getString(R.string.plugins_uninstall_ask, p.name))
            .setPositiveButton(R.string.plugins_uninstall, (d, w) -> {
                try {
                    Plugins.uninstall(this, p.pluginId);
                    changed = true;
                } catch (Exception ex) {
                    Toast.makeText(this, String.valueOf(ex.getMessage()), Toast.LENGTH_LONG).show();
                }
                refresh();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void addRepository() {
        EditText field = new EditText(this);
        field.setHint(R.string.plugins_repository_hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setSingleLine(true);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(field, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
            .setTitle(R.string.plugins_add_repository)
            .setView(box)
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                if (!Plugins.addRepository(this, field.getText().toString())) {
                    Toast.makeText(this, R.string.plugins_https_only, Toast.LENGTH_SHORT).show();
                }
                refresh();
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** Starts Miroir again, in a new process: plugins load only as it starts. */
    private void restart() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch == null || launch.getComponent() == null) return;
        stopService(new Intent(this, MiroirService.class));
        startActivity(Intent.makeRestartActivityTask(launch.getComponent()));
        Runtime.getRuntime().exit(0);
    }

    private TextView text(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(MainActivity.themeColor(this, R.attr.appTextMuted));
        t.setTextSize(14);
        t.setPadding(0, dp(8), 0, 0);
        return t;
    }

    /** A title, a line under it, and a button on the right when there's one. */
    private View row(String title, String summary, String action, View.OnClickListener onAction) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, 0);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(MainActivity.themeColor(this, R.attr.appText));
        t.setTextSize(15);
        texts.addView(t);
        if (summary != null) {
            TextView s = text(summary);
            s.setPadding(0, dp(2), 0, 0);
            texts.addView(s);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (action != null) {
            Button b = (Button) getLayoutInflater().inflate(R.layout.item_plugin_button, row, false);
            b.setText(action);
            b.setOnClickListener(onAction);
            row.addView(b);
        }
        return row;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
