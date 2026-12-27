package com.miroir;

import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

/** The TVs in "Where the stream goes": Google Cast and DLNA, each with its picker and the ones playing now. */
final class CastPage {
    interface Caster {
        void castTo(String kind, String host, int port, String name);
        void stopCast(String host);
    }

    private final MainActivity activity;
    private final Caster caster;
    private final Runnable onChange;
    private final LinearLayout castList, dlnaList;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TvFinder finder;
    private String kind;
    private AlertDialog dialog;
    private ListView tvList;
    private TextView tvEmpty;
    private final List<CastFinder.Tv> tvs = new ArrayList<>();

    private final BroadcastReceiver changed = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { refresh(); }
    };

    CastPage(MainActivity activity, Caster caster, Runnable onChange) {
        this.activity = activity;
        this.caster = caster;
        this.onChange = onChange;
        castList = activity.findViewById(R.id.list_casts);
        dlnaList = activity.findViewById(R.id.list_dlna);
        activity.findViewById(R.id.btn_cast).setOnClickListener(v -> choose(TvLink.CAST));
        activity.findViewById(R.id.btn_dlna).setOnClickListener(v -> choose(TvLink.DLNA));
        ContextCompat.registerReceiver(activity, changed, new IntentFilter(MiroirService.ACTION_CASTS_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED);
        refresh();
    }

    void destroy() {
        try { activity.unregisterReceiver(changed); } catch (IllegalArgumentException ignored) {}
        if (dialog != null) dialog.dismiss();
        stopFinding();
    }

    /** The TVs playing the stream, by name. */
    List<String> tvs() {
        List<String> names = new ArrayList<>();
        for (String c : MiroirService.castList()) names.add(c.split("\t")[1]);
        return names;
    }

    /** One row per TV: its name, how it's going, and Stop. */
    void refresh() {
        castList.removeAllViews();
        dlnaList.removeAllViews();
        for (String c : MiroirService.castList()) {
            String[] f = c.split("\t");
            LinearLayout list = TvLink.DLNA.equals(f[3]) ? dlnaList : castList;
            View row = activity.getLayoutInflater().inflate(R.layout.item_cast, list, false);
            ((TextView) row.findViewById(R.id.cast_name)).setText(f[1]);
            ((TextView) row.findViewById(R.id.cast_state)).setText(stateText(f[2]));
            Button stop = row.findViewById(R.id.cast_stop);
            stop.setContentDescription(activity.getString(R.string.cast_stop_named, f[1]));
            stop.setOnClickListener(v -> caster.stopCast(f[0]));
            list.addView(row);
        }
        onChange.run();
        if (dialog != null && dialog.isShowing()) showTvs();
    }

    private int stateText(String state) {
        switch (state) {
            case "PLAYING": return R.string.cast_playing;
            case "BUFFERING": return R.string.cast_loading;
            default: return R.string.cast_starting;
        }
    }

    private void choose(String kind) {
        this.kind = kind;
        ListView view = tvList = new ListView(activity);
        TextView empty = tvEmpty = new TextView(activity);
        empty.setText(R.string.cast_looking);
        int pad = (int) (24 * activity.getResources().getDisplayMetrics().density);
        empty.setPadding(pad, pad / 2, pad, pad / 2);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(empty);
        box.addView(view);
        view.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        view.setOnItemClickListener((parent, v, pos, id) -> {
            if (pos >= tvs.size()) return;
            CastFinder.Tv tv = tvs.get(pos);
            if (view.isItemChecked(pos)) caster.castTo(kind, tv.host, tv.port, tv.name);
            else caster.stopCast(tv.host);
        });
        dialog = new AlertDialog.Builder(activity)
            .setTitle(TvLink.DLNA.equals(kind) ? R.string.dlna_label : R.string.cast_label)
            .setView(box)
            .setPositiveButton(R.string.done, null)
            .setOnDismissListener(d -> { stopFinding(); dialog = null; tvList = null; tvEmpty = null; })
            .create();
        dialog.show();
        tvs.clear();
        TvFinder.Listener got = found -> {
            tvs.clear();
            tvs.addAll(found);
            showTvs();
        };
        finder = TvLink.DLNA.equals(kind) ? new DlnaFinder(activity, got) : new CastFinder(activity, got);
        finder.start();
        // Nothing after a while: most often the TV is off or on another network
        main.postDelayed(() -> { if (tvs.isEmpty()) empty.setText(R.string.cast_none); }, 8000);
        showTvs();
    }

    private void showTvs() {
        ListView view = tvList;
        if (dialog == null || view == null) return;
        List<String> names = new ArrayList<>();
        for (CastFinder.Tv tv : tvs) names.add(tv.name);
        view.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_list_item_multiple_choice, names));
        List<String> casting = new ArrayList<>();
        for (String c : MiroirService.castList()) if (c.endsWith("\t" + kind)) casting.add(c.split("\t")[0]);
        for (int i = 0; i < tvs.size(); i++) view.setItemChecked(i, casting.contains(tvs.get(i).host));
        tvEmpty.setVisibility(tvs.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void stopFinding() {
        main.removeCallbacksAndMessages(null);
        if (finder != null) finder.stop();
        finder = null;
    }
}
