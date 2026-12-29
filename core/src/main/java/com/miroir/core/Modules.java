package com.miroir.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The modules this build has, as the app listed them. */
public final class Modules {
    private static volatile List<Module> all = Collections.emptyList();

    private Modules() {}

    /** Once per process: the app's list, without the modules whose needs it doesn't have. */
    public static synchronized void install(List<Module> modules) {
        if (!all.isEmpty()) return;
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Module m : modules) ids.add(m.id());
        List<Module> usable = new ArrayList<>();
        for (Module m : modules) if (ids.containsAll(m.needs())) usable.add(m);
        all = Collections.unmodifiableList(usable);
    }

    /** For tests: as if the process started again. */
    public static synchronized void forget() { all = Collections.emptyList(); }

    public static List<Module> all() { return all; }

    public static <T> List<T> of(Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Module m : all) if (type.isInstance(m)) out.add(type.cast(m));
        return out;
    }

    /** The first module in that role, or null: for roles a build has one of (the screen, RTSP...). */
    public static <T> T first(Class<T> type) {
        for (Module m : all) if (type.isInstance(m)) return type.cast(m);
        return null;
    }

    public static Module find(String id) {
        for (Module m : all) if (m.id().equals(id)) return m;
        return null;
    }
}
