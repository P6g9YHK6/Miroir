package com.miroir.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A row a module declares for its page in the app: the app draws it, keeps it under
 * {@link #key}, and takes it over adb as SET by its key or any of its {@link #aliases}. Built-in
 * modules and plugins alike; the words are the app's, by name ({@link Words}).
 */
public final class Setting {
    public enum Kind {
        /** On or off, with a hint; the first one turns the target on */
        SWITCH,
        /** An address or a name, with an example and a check */
        TEXT,
        /** A key or token: hidden once typed, left out of diagnostics, adb only behind the PIN */
        SECRET,
        /** One of {@link #options} */
        SELECT,
        /** From {@link #min} to {@link #max} */
        LEVEL,
        /** A line the app fills in from the module's state: live, an address to copy */
        STATUS,
        /** The shared Who can watch block, for targets viewers connect to */
        WHO
    }

    public final String key;
    public final Kind kind;
    /** Its name; null for a switch named as its module is */
    public final String title;
    /** Only once the app's protection switch allows it over adb: it sends the stream out, or is a secret */
    public final boolean guarded;
    /** For {@link Kind#SELECT}: what it may be */
    public final List<String> options;
    /** Other adb names for it, such as push_rtmp_url beside rtmp_url */
    public final List<String> aliases;

    /** Words under it (a switch's), or null */
    public String hint;
    /** A text's example, shown while it's empty, or null */
    public String example;
    /** What a text must start with to be taken ("rtmp://"), empty for anything */
    public List<String> schemes = Collections.emptyList();
    /** The name of the view the app gives the row, so its code finds it; null for one made up */
    public String view;
    /** A status line in a fixed width font, its words selectable (addresses) */
    public boolean mono;
    /** A status's title above it and words below it, or null; {@link #group} names what holds all three */
    public String above, below, group;
    public int min, max;

    public Setting(String key, Kind kind, String title, boolean guarded, List<String> options, String... aliases) {
        this.key = key;
        this.kind = kind;
        this.title = title;
        this.guarded = guarded;
        this.options = options == null ? Collections.emptyList() : Collections.unmodifiableList(options);
        this.aliases = Collections.unmodifiableList(Arrays.asList(aliases));
    }

    public static Setting toggle(String key, String title, boolean guarded, String... aliases) {
        return new Setting(key, Kind.SWITCH, title, guarded, null, aliases);
    }

    public static Setting text(String key, String title, boolean guarded, String... aliases) {
        return new Setting(key, Kind.TEXT, title, guarded, null, aliases);
    }

    public static Setting secret(String key, String title, String... aliases) {
        return new Setting(key, Kind.SECRET, title, true, null, aliases);
    }

    /** A status line under the name {@code key}, which the app fills in; never a setting */
    public static Setting status(String key) { return new Setting(key, Kind.STATUS, null, false, null); }

    /** The shared Who can watch block */
    public static Setting who() { return new Setting("who", Kind.WHO, null, false, null); }

    public Setting hint(String words) { hint = words; return this; }
    public Setting example(String words) { example = words; return this; }
    public Setting schemes(String... s) { schemes = Collections.unmodifiableList(Arrays.asList(s)); return this; }
    public Setting view(String name) { view = name; return this; }
    public Setting mono() { mono = true; return this; }
    public Setting around(String above, String below, String group) { this.above = above; this.below = below; this.group = group; return this; }

    /** Whether it's kept and taken over adb: not a status or the shared block. */
    public boolean stored() { return kind != Kind.STATUS && kind != Kind.WHO; }

    /** Whether adb's {@code name} is this setting. */
    public boolean named(String name) { return stored() && (key.equals(name) || aliases.contains(name)); }

    /** Whether a text is one it takes: empty, or starting with one of its {@link #schemes}. */
    public boolean takes(String typed) {
        if (typed == null || typed.isEmpty() || schemes.isEmpty()) return true;
        String t = typed.toLowerCase(java.util.Locale.ROOT);
        for (String s : schemes) if (t.startsWith(s)) return true;
        return false;
    }
}
