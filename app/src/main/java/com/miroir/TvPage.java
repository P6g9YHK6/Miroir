package com.miroir;

import android.app.Activity;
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

import com.miroir.core.TvFinder;
import com.miroir.core.TvLink;
import com.miroir.core.Modules;
import com.miroir.core.TvTarget;

import java.util.ArrayList;
import java.util.List;

/** The TV targets in "Where the stream goes": one block each, its picker, and the TVs playing. */
public final class TvPage {
    public interface Caster {
        void castTo(String kind, String key, int port, String name);
        void stopCast(String key);
    }

    private final Activity activity;
    private final Caster caster;
    private final Runnable onChange;
    private final List<TvTarget> targets = Modules.of(TvTarget.class);
    private final List<LinearLayout> playingLists = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private TvFinder finder;
    private TvTarget picking;
    private AlertDialog dialog;
    private ListView tvList;
    private TextView tvEmpty;
    private final List<TvFinder.Tv> tvs = new ArrayList<>();

    private final BroadcastReceiver changed = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { refresh(); }
    };

    /** {@code changedAction} is the broadcast the service sends when the TVs playing change. */
    public TvPage(Activity activity, String changedAction, Caster caster, Runnable onChange) {
        this.activity = activity;
        this.caster = caster;
        this.onChange = onChange;
        LinearLayout box = activity.findViewById(R.id.list_tv_targets);
        for (TvTarget t : targets) {
            View block = activity.getLayoutInflater().inflate(R.layout.item_tv_target, box, false);
            ((TextView) block.findViewById(R.id.tv_target_title)).setText(t.title());
            ((TextView) block.findViewById(R.id.tv_target_hint)).setText(t.hint());
            block.findViewById(R.id.btn_tv_target).setOnClickListener(v -> choose(t));
            playingLists.add(block.findViewById(R.id.list_tv_playing));
            // Dividers go between targets: the first sits at the top of its card
            if (box.getChildCount() == 0) ((LinearLayout) block).getChildAt(0).setVisibility(View.GONE);
            box.addView(block);
        }
        activity.findViewById(R.id.card_tv_targets).setVisibility(targets.isEmpty() ? View.GONE : View.VISIBLE);
        ContextCompat.registerReceiver(activity, changed, new IntentFilter(changedAction), ContextCompat.RECEIVER_NOT_EXPORTED);
        refresh();
    }

    public void destroy() {
        try { activity.unregisterReceiver(changed); } catch (IllegalArgumentException ignored) {}
        if (dialog != null) dialog.dismiss();
        stopFinding();
    }

    /** The TVs playing the stream, by name. */
    public List<String> tvs() {
        List<String> names = new ArrayList<>();
        for (TvTarget t : targets) for (TvLink l : t.playing()) names.add(l.name());
        return names;
    }

    /** One row per TV: its name, how it's going, and Stop. */
    public void refresh() {
        for (int i = 0; i < targets.size(); i++) {
            LinearLayout list = playingLists.get(i);
            list.removeAllViews();
            for (TvLink l : targets.get(i).playing()) {
                View row = activity.getLayoutInflater().inflate(R.layout.item_cast, list, false);
                ((TextView) row.findViewById(R.id.cast_name)).setText(l.name());
                ((TextView) row.findViewById(R.id.cast_state)).setText(stateText(l.state()));
                Button stop = row.findViewById(R.id.cast_stop);
                stop.setContentDescription(activity.getString(R.string.cast_stop_named, l.name()));
                String key = l.key();
                stop.setOnClickListener(v -> caster.stopCast(key));
                list.addView(row);
            }
        }
        onChange.run();
        if (dialog != null && dialog.isShowing()) showTvs();
    }

    private static int stateText(TvLink.State state) {
        switch (state) {
            case PLAYING: return R.string.cast_playing;
            case BUFFERING: return R.string.cast_loading;
            default: return R.string.cast_starting;
        }
    }

    private void choose(TvTarget target) {
        picking = target;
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
            TvFinder.Tv tv = tvs.get(pos);
            if (view.isItemChecked(pos)) caster.castTo(target.id(), tv.key, tv.port, tv.name);
            else caster.stopCast(tv.key);
        });
        dialog = new AlertDialog.Builder(activity)
            .setTitle(target.title())
            .setView(box)
            .setPositiveButton(R.string.done, null)
            .setOnDismissListener(d -> { stopFinding(); dialog = null; tvList = null; tvEmpty = null; picking = null; })
            .create();
        dialog.show();
        tvs.clear();
        finder = target.finder(activity, found -> {
            tvs.clear();
            tvs.addAll(found);
            showTvs();
        });
        finder.start();
        // Nothing after a while: most often the TV is off or on another network
        main.postDelayed(() -> { if (tvs.isEmpty()) empty.setText(R.string.cast_none); }, 8000);
        showTvs();
    }

    private void showTvs() {
        ListView view = tvList;
        TvTarget target = picking;
        if (dialog == null || view == null || target == null) return;
        List<String> names = new ArrayList<>();
        for (TvFinder.Tv tv : tvs) names.add(tv.name);
        view.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_list_item_multiple_choice, names));
        List<String> playing = new ArrayList<>();
        for (TvLink l : target.playing()) playing.add(l.key());
        for (int i = 0; i < tvs.size(); i++) view.setItemChecked(i, playing.contains(tvs.get(i).key));
        tvEmpty.setVisibility(tvs.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void stopFinding() {
        main.removeCallbacksAndMessages(null);
        if (finder != null) finder.stop();
        finder = null;
    }
}
