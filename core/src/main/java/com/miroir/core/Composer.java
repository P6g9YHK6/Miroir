package com.miroir.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A chain of mod steps, run top to bottom: any kind this build has, any number of times, in any
 * order. Kept as one line of JSON, {@code [{"kind":"stamp","on":true,"set":"br"}, ...]}.
 * Each change makes a new list, so the threads that run the chain read it without a lock.
 */
public final class Composer<S extends Step> {
    /** One place in the chain: its kind, its step, and whether it's on. */
    public static final class Entry<S extends Step> {
        public final ModKind<S> kind;
        public final S step;
        public final boolean on;

        Entry(ModKind<S> kind, S step, boolean on) {
            this.kind = kind;
            this.step = step;
            this.on = on;
        }
    }

    private final Class<? extends ModKind<S>> type;
    private final List<ModKind<S>> fixed;
    private volatile List<Entry<S>> chain = Collections.emptyList();

    private Composer(Class<? extends ModKind<S>> type) {
        this.type = type;
        fixed = null;
    }

    /** With these kinds, not the build's: for tests. */
    public Composer(List<ModKind<S>> kinds) {
        type = null;
        fixed = kinds;
    }

    public static Composer<VideoStep> video() { return new Composer<>(VideoMod.class); }

    public static Composer<AudioStep> audio() { return new Composer<>(AudioMod.class); }

    /** The kinds this build has, which {@link #add} takes. */
    @SuppressWarnings("unchecked")
    public List<ModKind<S>> kinds() {
        if (fixed != null) return fixed;
        List<ModKind<S>> out = new ArrayList<>();
        for (Module m : Modules.of(type)) out.add((ModKind<S>) m);
        return out;
    }

    public ModKind<S> kind(String id) {
        for (ModKind<S> k : kinds()) if (k.id().equals(id)) return k;
        return null;
    }

    public List<Entry<S>> chain() { return chain; }

    public int size() { return chain.size(); }

    public Entry<S> get(int i) { return chain.get(i); }

    public boolean anyOn() {
        for (Entry<S> e : chain) if (e.on) return true;
        return false;
    }

    /** The steps that are on, in order; made again only when the chain changes. */
    public List<S> on() {
        List<Entry<S>> c = chain;
        OnSteps<S> o = onSteps;
        if (o == null || o.of != c) onSteps = o = new OnSteps<>(c);
        return o.steps;
    }

    // The frame loop asks for the steps that are on many times a second
    private volatile OnSteps<S> onSteps;

    private static final class OnSteps<S extends Step> {
        final List<Entry<S>> of;
        final List<S> steps;

        OnSteps(List<Entry<S>> of) {
            this.of = of;
            List<S> out = new ArrayList<>();
            for (Entry<S> e : of) if (e.on) out.add(e.step);
            steps = Collections.unmodifiableList(out);
        }
    }

    /** Whether a step of this kind is on. */
    public boolean on(String kind) {
        for (Entry<S> e : chain) if (e.on && e.kind.id().equals(kind)) return true;
        return false;
    }

    /**
     * The chain from its JSON; kinds this build doesn't have are left out. A step already in the
     * chain is kept for the same kind (an equalizer keeps its filters, a stamp its picture).
     */
    public synchronized void load(String json) {
        List<Entry<S>> old = new ArrayList<>(chain), out = new ArrayList<>();
        JSONArray a;
        try {
            a = json == null || json.trim().isEmpty() ? new JSONArray() : new JSONArray(json);
        } catch (JSONException e) {
            return;
        }
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            ModKind<S> k = kind(o.optString("kind"));
            if (k == null) continue;
            S step = null;
            for (int j = 0; j < old.size(); j++) {
                if (old.get(j).kind == k) {
                    step = old.remove(j).step;
                    break;
                }
            }
            if (step == null) step = k.step();
            step.set(o.optString("set", ""));
            out.add(new Entry<>(k, step, o.optBoolean("on", true)));
        }
        chain = Collections.unmodifiableList(out);
    }

    public String save() {
        JSONArray a = new JSONArray();
        try {
            for (Entry<S> e : chain) a.put(new JSONObject().put("kind", e.kind.id()).put("on", e.on).put("set", e.step.value()));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return a.toString();
    }

    /** A new step of {@code kind}, on, at the end; returns its place. */
    public synchronized int add(ModKind<S> kind) {
        List<Entry<S>> c = new ArrayList<>(chain);
        c.add(new Entry<>(kind, kind.step(), true));
        chain = Collections.unmodifiableList(c);
        return c.size() - 1;
    }

    /** A new step of {@code kind}, on, at place {@code at}, set to {@code value} when given. */
    public synchronized void insert(ModKind<S> kind, int at, String value) {
        List<Entry<S>> c = new ArrayList<>(chain);
        S step = kind.step();
        if (value != null) step.set(value);
        c.add(Math.max(0, Math.min(c.size(), at)), new Entry<>(kind, step, true));
        chain = Collections.unmodifiableList(c);
    }

    /** A copy of the step at {@code i}, set the same way, just under it. */
    public synchronized void duplicate(int i) {
        List<Entry<S>> c = new ArrayList<>(chain);
        Entry<S> e = c.get(i);
        S copy = e.kind.step();
        copy.set(e.step.value());
        c.add(i + 1, new Entry<>(e.kind, copy, e.on));
        chain = Collections.unmodifiableList(c);
    }

    public synchronized void remove(int i) {
        List<Entry<S>> c = new ArrayList<>(chain);
        c.remove(i);
        chain = Collections.unmodifiableList(c);
    }

    /** The step at {@code from} moves to {@code to}, the others close up around it. */
    public synchronized void move(int from, int to) {
        List<Entry<S>> c = new ArrayList<>(chain);
        to = Math.max(0, Math.min(c.size() - 1, to));
        if (from == to) return;
        c.add(to, c.remove(from));
        chain = Collections.unmodifiableList(c);
    }

    public synchronized void on(int i, boolean on) {
        List<Entry<S>> c = new ArrayList<>(chain);
        Entry<S> e = c.get(i);
        c.set(i, new Entry<>(e.kind, e.step, on));
        chain = Collections.unmodifiableList(c);
    }

    /**
     * For a switch with one setting, such as adb's "timestamp" or ONVIF's clock: on turns the first
     * step of {@code kind} on, set to {@code value} when given, and adds one when there's none; off
     * turns every step of it off. Returns whether the chain changed.
     */
    public synchronized boolean turn(String kind, boolean on, String value) {
        ModKind<S> k = kind(kind);
        if (k == null) return false;
        String before = save();
        List<Entry<S>> c = new ArrayList<>(chain);
        boolean found = false;
        for (int i = 0; i < c.size(); i++) {
            Entry<S> e = c.get(i);
            if (e.kind != k) continue;
            if (on && !found) {
                if (value != null) e.step.set(value);
                c.set(i, new Entry<>(k, e.step, true));
                found = true;
            } else if (!on) {
                c.set(i, new Entry<>(k, e.step, false));
            }
        }
        if (on && !found) {
            S step = k.step();
            if (value != null) step.set(value);
            c.add(new Entry<>(k, step, true));
        }
        chain = Collections.unmodifiableList(c);
        return !before.equals(save());
    }

    /** The first step of {@code kind} that's on, or null. */
    public S first(String kind) {
        for (Entry<S> e : chain) if (e.on && e.kind.id().equals(kind)) return e.step;
        return null;
    }

    /**
     * What the whole chain does to the screen's place: mirrored left to right, upside down, and
     * whether its sides are swapped first (a quarter turn is a swap and a flip).
     */
    public static boolean[] flips(List<VideoStep> on) {
        boolean x = false, y = false, swap = false;
        for (VideoStep s : on) {
            int t = ((s.turn() % 360) + 360) % 360;
            boolean quarter = t == 90 || t == 270;
            // Swapped, a flip before it is on the other axis now
            if (quarter) { boolean k = x; x = y; y = k; }
            x ^= s.flipX() ^ (t == 90 || t == 180);
            y ^= s.flipY() ^ (t == 180 || t == 270);
            swap ^= quarter;
        }
        return new boolean[]{x, y, swap};
    }

    /** "stamp br, gray" for the logs. */
    public String describe() {
        StringBuilder b = new StringBuilder();
        for (Entry<S> e : chain) {
            if (!e.on) continue;
            if (b.length() > 0) b.append(", ");
            b.append(e.kind.id());
            String v = e.step.value();
            if (!v.isEmpty()) b.append(' ').append(v);
        }
        return b.length() == 0 ? "off" : b.toString();
    }
}
