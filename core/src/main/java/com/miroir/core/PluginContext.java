package com.miroir.core;

import android.content.Context;

/** What the app offers a plugin as it starts. */
public interface PluginContext {
    /** As in its plugin.json. */
    String pluginId();

    Context context();

    /**
     * One of the app's strings by name, in the phone's language, filled with {@code args};
     * the name itself when the app has none of that name. A plugin's words live in the app.
     */
    String text(String name, Object... args);
}
