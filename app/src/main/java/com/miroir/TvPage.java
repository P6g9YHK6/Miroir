package com.miroir;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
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

/** "Play on a TV" in "Where the stream goes": one row and picker over every TV target, and the TVs playing. */
public final class TvPage {
    public interface Caster {
        void castTo(String kind, String key, int port, String name);
        void stopCast(String key);
    }

    private final Activity activity;
    private final Caster caster;
    private final Runnable onChange;
    /** The preferred first: a TV found by several plays over the first */
    private final List<TvTarget> targets = Modules.of(TvTarget.class);
    private final Handler main = new Handler(Looper.getMainLooper());
    private LinearLayout playingList;
    private String title;
    /** Each picker's finders; a late answer from a closed one is dropped */
    private int round;
    private final List<TvFinder> finders = new ArrayList<>();
    private final List<List<TvFinder.Tv>> found = new ArrayList<>();
    private AlertDialog dialog;
    private ListView tvList;
    private TextView tvEmpty;
    private List<TvList.Item> tvs = new ArrayList<>();

    private final BroadcastReceiver changed = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { refresh(); }
    };

    /** {@code changedAction} is the broadcast the service sends when the TVs playing change. */
    public TvPage(Activity activity, String changedAction, Caster caster, Runnable onChange) {
        this.activity = activity;
        this.caster = caster;
        this.onChange = onChange;
        LinearLayout box = activity.findViewById(R.id.list_tv_targets);
        if (!targets.isEmpty()) {
            View block = activity.getLayoutInflater().inflate(R.layout.item_tv_target, box, false);
            // One target alone keeps its own name and hint
            boolean one = targets.size() == 1;
            title = one ? targets.get(0).title(activity) : activity.getString(R.string.tv_label);
            ((TextView) block.findViewById(R.id.tv_target_title)).setText(title);
            ((TextView) block.findViewById(R.id.tv_target_hint)).setText(one ? targets.get(0).hint(activity) : activity.getString(R.string.tv_hint));
            block.findViewById(R.id.btn_tv_target).setOnClickListener(v -> choose());
            playingList = block.findViewById(R.id.list_tv_playing);
            ((LinearLayout) block).getChildAt(0).setVisibility(View.GONE);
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

    /** One row per TV: its name, how it's going and over what, and Stop. */
    public void refresh() {
        if (playingList != null) {
            playingList.removeAllViews();
            for (TvTarget t : targets) {
                for (TvLink l : t.playing()) {
                    View row = activity.getLayoutInflater().inflate(R.layout.item_cast, playingList, false);
                    ((TextView) row.findViewById(R.id.cast_name)).setText(l.name());
                    ((TextView) row.findViewById(R.id.cast_state)).setText(activity.getString(R.string.tv_state_over,
                        activity.getString(stateText(l.state())), t.tag(activity)));
                    Button stop = row.findViewById(R.id.cast_stop);
                    stop.setContentDescription(activity.getString(R.string.cast_stop_named, l.name()));
                    String key = l.key();
                    stop.setOnClickListener(v -> caster.stopCast(key));
                    playingList.addView(row);
                }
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

    private void choose() {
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
            TvList.Item item = tvs.get(pos);
            TvFinder.Tv tv = item.tv;
            if (view.isItemChecked(pos)) caster.castTo(targets.get(item.target).id(), tv.key, tv.port, tv.name);
            else for (String key : playingOn(TvList.hostOf(tv.key))) caster.stopCast(key);
        });
        dialog = new AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(R.string.done, null)
            .setOnDismissListener(d -> { stopFinding(); dialog = null; tvList = null; tvEmpty = null; })
            .create();
        dialog.show();
        stopFinding();
        int mine = ++round;
        for (int i = 0; i < targets.size(); i++) found.add(new ArrayList<>());
        for (int i = 0; i < targets.size(); i++) {
            int at = i;
            TvFinder f = targets.get(i).finder(activity, list -> {
                if (mine != round || at >= found.size()) return;
                found.set(at, new ArrayList<>(list));
                tvs = TvList.merge(found);
                showTvs();
            });
            finders.add(f);
            f.start();
        }
        tvs = new ArrayList<>();
        // Nothing after a while: most often the TV is off or on another network
        main.postDelayed(() -> { if (tvs.isEmpty()) empty.setText(R.string.cast_none); }, 8000);
        showTvs();
    }

    /** The keys playing on a host, over any target */
    private List<String> playingOn(String host) {
        List<String> keys = new ArrayList<>();
        for (TvTarget t : targets) for (TvLink l : t.playing()) if (TvList.hostOf(l.key()).equals(host)) keys.add(l.key());
        return keys;
    }

    private void showTvs() {
        ListView view = tvList;
        if (dialog == null || view == null) return;
        List<CharSequence> names = new ArrayList<>();
        int dim = secondaryColor();
        for (TvList.Item i : tvs) {
            SpannableStringBuilder line = new SpannableStringBuilder(i.tv.name != null ? i.tv.name : i.tv.key);
            line.append("  ");
            int from = line.length();
            line.append(targets.get(i.target).tag(activity));
            line.setSpan(new RelativeSizeSpan(0.8f), from, line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            line.setSpan(new ForegroundColorSpan(dim), from, line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            names.add(line);
        }
        view.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_list_item_multiple_choice, names));
        for (int i = 0; i < tvs.size(); i++) view.setItemChecked(i, !playingOn(TvList.hostOf(tvs.get(i).tv.key)).isEmpty());
        tvEmpty.setVisibility(tvs.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private int secondaryColor() {
        TypedValue v = new TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.textColorSecondary, v, true)) {
            if (v.resourceId != 0) return ContextCompat.getColor(activity, v.resourceId);
            return v.data;
        }
        return 0xff808080;
    }

    private void stopFinding() {
        round++;
        main.removeCallbacksAndMessages(null);
        for (TvFinder f : finders) f.stop();
        finders.clear();
        found.clear();
    }
}
