package com.miroir;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import com.miroir.core.AppFeature;
import com.miroir.core.Module;
import com.miroir.core.Modules;

import java.util.ArrayList;
import java.util.List;

/** The About page: the version, where the app lives, this device's facts and the licences. */
final class AboutPage {

    private static final String REPO = "https://github.com/P6g9YHK6/Miroir";

    private final MainActivity activity;

    AboutPage(MainActivity activity) {
        this.activity = activity;
        TextView pill = activity.findViewById(R.id.tv_version);
        pill.setText(label(activity) + " · " + activity.getString(Light.ON ? R.string.about_edition_light : R.string.about_edition_full));
        // Only the version here hides the egg; the others open this page
        for (AppFeature f : Modules.of(AppFeature.class)) f.decorate("version", pill);

        link(R.id.row_about_source, REPO);
        link(R.id.row_about_website, "https://p6g9yhk6.github.io/Miroir/");
        link(R.id.row_about_releases, REPO + "/releases");
        link(R.id.row_about_fdroid, "https://f-droid.org/packages/com.miroir/");
        String facts = facts();
        // The page names how many modules; Copy and the report carry which
        ((TextView) activity.findViewById(R.id.tv_about_facts)).setText(facts.substring(0, facts.lastIndexOf(':')));
        link(R.id.row_about_report, REPO + "/issues/new?body=" + Uri.encode("\n\n---\n" + facts));
        activity.findViewById(R.id.btn_about_copy).setOnClickListener(v -> copy(facts));
        // A TV's clipboard reaches nobody, and selectable text would only be one more stop for the remote
        if (AdaptiveLayout.isTv(activity)) {
            activity.findViewById(R.id.btn_about_copy).setVisibility(View.GONE);
            ((TextView) activity.findViewById(R.id.tv_about_facts)).setTextIsSelectable(false);
        }

        ViewGroup list = activity.findViewById(R.id.list_about_licenses);
        license(list, Licenses.MIROIR);
        for (String[] library : Licenses.LIBRARIES) license(list, library);
        // Light ships without remote control and WHIP, which the note is about
        if (Light.ON) activity.findViewById(R.id.tv_about_licenses_hint).setVisibility(View.GONE);
    }

    /** A debug build is named after its commit, which takes no "v". */
    static String label(Context c) {
        return BuildConfig.DEBUG ? BuildConfig.VERSION_NAME : c.getString(R.string.version_label, BuildConfig.VERSION_NAME);
    }

    /** What a bug report needs: the app, the Android, the phone and the modules in it. */
    static String facts() {
        List<String> ids = new ArrayList<>();
        // A hidden module stays hidden here too
        for (Module m : Modules.all()) if (m.onMap()) ids.add(m.id());
        return "Miroir " + BuildConfig.VERSION_NAME + (Light.ON ? ", Light" : ", Full") + "\n"
            + "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n"
            + Build.MANUFACTURER + " " + Build.MODEL + "\n"
            + ids.size() + " modules: " + String.join(", ", ids);
    }

    private void link(int row, String url) {
        activity.findViewById(row).setOnClickListener(v -> {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ignored) {
                // No browser, as on some TVs
            }
        });
    }

    private void copy(String facts) {
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.about_device), facts));
        // Android 13 and newer show their own note of it
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(activity, R.string.copied, Toast.LENGTH_SHORT).show();
    }

    private void license(ViewGroup list, String[] entry) {
        View row = LayoutInflater.from(activity).inflate(R.layout.row_license, list, false);
        ((TextView) row.findViewById(R.id.tv_license_name)).setText(entry[0]);
        ((TextView) row.findViewById(R.id.tv_license_id)).setText("BouncyCastle".equals(entry[2]) ? "MIT" : entry[2]);
        row.setOnClickListener(v -> Licenses.show(activity, entry));
        list.addView(row);
    }
}
