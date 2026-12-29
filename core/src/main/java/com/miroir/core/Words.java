package com.miroir.core;

import android.content.Context;

/**
 * The app's words, by name: how modules and plugins alike get their text in every language the
 * app speaks. A name the app doesn't have comes back as itself.
 */
public final class Words {
    private Words() {}

    @android.annotation.SuppressLint("DiscouragedApi")
    public static String get(Context c, String name, Object... args) {
        int id = c.getResources().getIdentifier(name, "string", c.getPackageName());
        if (id == 0) return name;
        return args.length == 0 ? c.getString(id) : c.getString(id, args);
    }
}
