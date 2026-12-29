package com.miroir;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.appcompat.widget.SwitchCompat;

import com.miroir.core.Composer;
import com.miroir.core.ModKind;
import com.miroir.core.Step;

import java.util.ArrayList;
import java.util.List;

/**
 * A composer's page: its chain, top to bottom, one row a step. A row is dragged by its dots, or
 * moved from its menu; tapped, it opens its settings. Add a mod takes any kind the build has.
 * The source has a row too: always on, moved like the others, never removed.
 */
final class ComposerPage<S extends Step> {

    interface Host {
        /** The chain changed: send it to a running stream and refresh the summaries. */
        void changed();
    }

    private static final int MENU_SETTINGS = 1, MENU_UP = 2, MENU_DOWN = 3, MENU_DUPLICATE = 4, MENU_REMOVE = 5;

    private final Activity activity;
    private final Settings settings;
    private final String key;
    private final Composer<S> composer;
    private final LinearLayout list;
    private final Host host;

    ComposerPage(Activity a, Settings settings, String key, Composer<S> composer, int listId, int addId, Host host) {
        this.activity = a;
        this.settings = settings;
        this.key = key;
        this.composer = composer;
        this.host = host;
        list = a.findViewById(listId);
        a.findViewById(addId).setOnClickListener(v -> showAdd());
        reload();
    }

    /** Whether this build has any kind to add: without, the page and its row don't show. */
    boolean has() { return !composer.kinds().isEmpty(); }

    Composer<S> composer() { return composer; }

    /** The chain as the settings have it now, such as after an NVR changed it. */
    void reload() {
        composer.load(settings.getString(key, "[]"));
        render();
    }

    /** The steps that are on, by name, for the page's row. */
    String summary() {
        List<String> on = new ArrayList<>();
        for (Composer.Entry<S> e : composer.chain()) if (e.on && !e.source()) on.add(e.kind.name(activity));
        return on.isEmpty() ? activity.getString(R.string.mods_none) : android.text.TextUtils.join(", ", on);
    }

    /** For adb's one-setting keys, such as "grayscale": the chain changed from outside its page. */
    void changedOutside() {
        save();
    }

    /** The rows made again, such as when the source's name changed. */
    void refresh() {
        render();
    }

    private void save() {
        settings.putString(key, composer.save());
        host.changed();
        // Often from a row's own touch or switch: the rows are made again once that's over
        list.post(this::render);
    }

    private void render() {
        list.removeAllViews();
        LayoutInflater in = LayoutInflater.from(activity);
        List<Composer.Entry<S>> chain = composer.chain();
        for (int i = 0; i < chain.size(); i++) {
            Composer.Entry<S> e = chain.get(i);
            int at = i;
            String name = e.source() ? composer.sourceName() : e.kind.name(activity);
            View row = in.inflate(R.layout.item_mod_step, list, false);
            ((TextView) row.findViewById(R.id.tv_mod_step_number)).setText(String.valueOf(i + 1));
            ((TextView) row.findViewById(R.id.tv_mod_step_name)).setText(name);
            TextView summary = row.findViewById(R.id.tv_mod_step_summary);
            String s = e.source() ? activity.getString(R.string.source_label) : e.step.summary(activity);
            summary.setText(s);
            summary.setVisibility(s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
            if (e.source()) {
                // Read as one: "Screen, Source", not a second "Screen" beside the Picture page's
                row.findViewById(R.id.tv_mod_step_name).setContentDescription(name + ", " + s);
                summary.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            SwitchCompat sw = row.findViewById(R.id.switch_mod_step);
            // The source is always on: no switch
            if (e.source()) {
                ((android.view.ViewGroup) row).removeView(sw);
            } else {
                sw.setChecked(e.on);
                sw.setContentDescription(name);
                sw.setOnCheckedChangeListener((b, on) -> { composer.on(at, on); save(); });
            }
            View more = row.findViewById(R.id.btn_mod_step_more);
            more.setContentDescription(activity.getString(R.string.composer_more, name));
            more.setOnClickListener(v -> menu(v, at));
            // Alone, the source has nowhere to go
            more.setVisibility(e.source() && chain.size() == 1 ? View.INVISIBLE : View.VISIBLE);
            if (hasSettings(e.step)) row.setOnClickListener(v -> showSettings(at));
            else row.setBackground(null);
            View handle = row.findViewById(R.id.handle_mod_step);
            // A screen reader or a remote moves it from its menu; the name is for pointing devices
            androidx.appcompat.widget.TooltipCompat.setTooltipText(handle, activity.getString(R.string.composer_drag, name));
            drag(handle, row, at);
            list.addView(row);
        }
    }

    private boolean hasSettings(Step s) {
        return s.words() != null || s.levels() != null || !s.picks(activity).isEmpty() || !s.rows(activity).isEmpty();
    }

    private void menu(View anchor, int at) {
        PopupMenu p = new PopupMenu(activity, anchor);
        Menu m = p.getMenu();
        if (hasSettings(composer.get(at).step)) m.add(0, MENU_SETTINGS, 0, R.string.settings);
        if (at > 0) m.add(0, MENU_UP, 1, R.string.composer_up);
        if (at < composer.size() - 1) m.add(0, MENU_DOWN, 2, R.string.composer_down);
        if (!composer.get(at).source()) {
            m.add(0, MENU_DUPLICATE, 3, R.string.composer_duplicate);
            m.add(0, MENU_REMOVE, 4, R.string.remove);
        }
        p.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case MENU_SETTINGS: showSettings(at); return true;
                case MENU_UP: composer.move(at, at - 1); break;
                case MENU_DOWN: composer.move(at, at + 1); break;
                case MENU_DUPLICATE: composer.duplicate(at); break;
                default: composer.remove(at); break;
            }
            save();
            return true;
        });
        p.show();
    }

    /** Held by its dots, the row follows the finger; the others make room; let go, it takes that place. */
    @SuppressLint("ClickableViewAccessibility")
    private void drag(View handle, View row, int from) {
        float[] start = new float[1];
        int[] to = {from};
        handle.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = ev.getRawY();
                    to[0] = from;
                    row.setElevation(8 * activity.getResources().getDisplayMetrics().density);
                    row.setAlpha(.9f);
                    // The page doesn't scroll while a step is held
                    row.getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dy = ev.getRawY() - start[0];
                    row.setTranslationY(dy);
                    float centre = row.getTop() + row.getHeight() / 2f + dy;
                    int target = 0;
                    for (int j = 0; j < list.getChildCount(); j++) {
                        View o = list.getChildAt(j);
                        if (j != from && o.getTop() + o.getHeight() / 2f < centre) target++;
                    }
                    to[0] = target;
                    for (int j = 0; j < list.getChildCount(); j++) {
                        if (j == from) continue;
                        float shift = from < j && j <= target ? -row.getHeight() : target <= j && j < from ? row.getHeight() : 0;
                        list.getChildAt(j).animate().translationY(shift).setDuration(120).start();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    row.setElevation(0);
                    row.setAlpha(1);
                    row.setTranslationY(0);
                    for (int j = 0; j < list.getChildCount(); j++) list.getChildAt(j).animate().cancel();
                    if (to[0] != from && ev.getActionMasked() == MotionEvent.ACTION_UP) {
                        composer.move(from, to[0]);
                        save();
                    } else {
                        list.post(this::render);
                    }
                    return true;
                default:
                    return false;
            }
        });
    }

    /** Kinds the Add list leaves out, such as the camera bubble on a phone with no camera. */
    private final java.util.Set<String> hidden = new java.util.HashSet<>();

    void hide(String kind) { hidden.add(kind); }

    private void showAdd() {
        List<ModKind<S>> kinds = new ArrayList<>(composer.kinds());
        for (java.util.Iterator<ModKind<S>> it = kinds.iterator(); it.hasNext(); ) if (hidden.contains(it.next().id())) it.remove();
        String[] names = new String[kinds.size()];
        for (int i = 0; i < names.length; i++) names[i] = kinds.get(i).name(activity);
        new AlertDialog.Builder(activity)
            .setTitle(R.string.composer_add)
            .setItems(names, (d, which) -> {
                int at = composer.add(kinds.get(which));
                save();
                if (hasSettings(composer.get(at).step)) showSettings(at);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** What the step offers: its picks, its words, its levels. Each change goes to the stream at once. */
    private void showSettings(int at) {
        Composer.Entry<S> e = composer.get(at);
        S step = e.step;
        View v = LayoutInflater.from(activity).inflate(R.layout.dialog_mod_step, null);
        TextView hint = v.findViewById(R.id.tv_mod_hint);
        String h = e.kind.hint(activity);
        hint.setText(h);
        hint.setVisibility(h == null ? View.GONE : View.VISIBLE);
        RadioGroup picks = v.findViewById(R.id.group_mod_picks);
        LinearLayout levels = v.findViewById(R.id.list_mod_levels);
        List<String> names = step.picks(activity);
        for (int i = 0; i < names.size(); i++) {
            RadioButton b = new RadioButton(activity);
            b.setId(View.generateViewId());
            b.setText(names.get(i));
            b.setMinHeight((int) (48 * activity.getResources().getDisplayMetrics().density));
            b.setChecked(i == step.picked());
            int which = i;
            b.setOnClickListener(x -> {
                step.pick(which);
                showLevels(levels, step);
                save();
            });
            picks.addView(b);
        }
        // More rows of choices, each under its title
        LinearLayout rows = v.findViewById(R.id.list_mod_rows);
        List<List<String>> more = step.rows(activity);
        for (int r = 0; r < more.size(); r++) {
            TextView title = new TextView(activity, null, 0, R.style.Label);
            title.setText(more.get(r).get(0));
            title.setPadding(0, (int) (12 * activity.getResources().getDisplayMetrics().density), 0, 0);
            rows.addView(title);
            RadioGroup g = new RadioGroup(activity);
            for (int i = 1; i < more.get(r).size(); i++) {
                RadioButton b = new RadioButton(activity);
                b.setId(View.generateViewId());
                b.setText(more.get(r).get(i));
                b.setMinHeight((int) (48 * activity.getResources().getDisplayMetrics().density));
                b.setChecked(i - 1 == step.rowPicked(r));
                int row = r, which = i - 1;
                b.setOnClickListener(x -> {
                    step.rowPick(row, which);
                    save();
                });
                g.addView(b);
            }
            rows.addView(g);
        }
        EditText words = v.findViewById(R.id.edit_mod_words);
        boolean hasWords = step.words() != null;
        words.setVisibility(hasWords ? View.VISIBLE : View.GONE);
        v.findViewById(R.id.label_mod_words).setVisibility(hasWords ? View.VISIBLE : View.GONE);
        if (hasWords) {
            words.setText(step.words());
            words.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable s) {
                    step.words(s.toString());
                    save();
                }
            });
        }
        showLevels(levels, step);
        new AlertDialog.Builder(activity)
            .setTitle(e.kind.name(activity))
            .setView(v)
            .setPositiveButton(android.R.string.ok, null)
            .show();
    }

    @SuppressLint("SetTextI18n")
    private void showLevels(LinearLayout into, S step) {
        into.removeAllViews();
        int[] now = step.levels();
        if (now == null) return;
        String[] names = step.levelNames(activity);
        int min = step.levelMin(), max = step.levelMax(), by = Math.max(1, step.levelStep());
        int[] stops = new int[(max - min) / by + 1];
        String[] ends = new String[stops.length];
        for (int i = 0; i < stops.length; i++) {
            stops[i] = min + i * by;
            // The ends, and zero when it's between them
            ends[i] = i == 0 || i == stops.length - 1 || (stops[i] == 0 && min < 0) ? step.levelEnd(stops[i]) : "";
        }
        LayoutInflater in = LayoutInflater.from(activity);
        for (int i = 0; i < now.length; i++) {
            int band = i;
            View row = in.inflate(R.layout.item_mod_level, into, false);
            TextView label = row.findViewById(R.id.label_mod_level), value = row.findViewById(R.id.value_mod_level);
            label.setText(i < names.length ? names[i] : String.valueOf(i + 1));
            ValueBar bar = row.findViewById(R.id.bar_mod_level);
            bar.setId(View.generateViewId());
            label.setLabelFor(bar.getId());
            bar.setStops(stops, ends);
            bar.setValue(now[i]);
            value.setText(step.levelText(now[i]));
            bar.setListener(x -> {
                int[] l = step.levels();
                if (l == null) return;
                l[band] = x;
                step.levels(l);
                // A step may hold a level back, as a crop that would leave too little
                int[] held = step.levels();
                int got = held != null ? held[band] : x;
                if (got != x) bar.setValue(got);
                value.setText(step.levelText(got));
                save();
            });
            into.addView(row);
        }
    }
}
