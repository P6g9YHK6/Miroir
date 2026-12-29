package com.miroir.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A setting a module declares: the app keeps it under {@link #key}, shows it, and takes it over
 * adb as SET by its key or any of its {@link #aliases}.
 */
public final class Setting {
    public enum Kind { SWITCH, TEXT, SECRET, SELECT }

    public final String key;
    public final Kind kind;
    /** Its name, one of the app's words (see {@link Words}); null for a switch named as its module is */
    public final String title;
    /** Only once the app's protection switch allows it over adb: it sends the stream out, or is a secret */
    public final boolean guarded;
    /** For {@link Kind#SELECT}: what it may be */
    public final List<String> options;
    /** Other adb names for it, such as push_rtmp_url beside rtmp_url */
    public final List<String> aliases;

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

    /** Whether adb's {@code name} is this setting. */
    public boolean named(String name) { return key.equals(name) || aliases.contains(name); }
}
