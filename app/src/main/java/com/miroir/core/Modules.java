package com.miroir.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The modules this build has, as the app listed them. */
public final class Modules {
    private static volatile List<Module> all = Collections.emptyList();

    private Modules() {}

    /** Once per process: the app's list. */
    public static synchronized void install(List<Module> modules) {
        if (all.isEmpty()) all = Collections.unmodifiableList(new ArrayList<>(modules));
    }

    public static List<Module> all() { return all; }

    public static <T> List<T> of(Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Module m : all) if (type.isInstance(m)) out.add(type.cast(m));
        return out;
    }

    public static Module find(String id) {
        for (Module m : all) if (m.id().equals(id)) return m;
        return null;
    }
}
