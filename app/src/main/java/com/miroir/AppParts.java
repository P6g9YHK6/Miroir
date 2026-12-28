package com.miroir;

import android.content.Context;

import com.miroir.core.Part;
import com.miroir.core.Part.Use;

import java.util.ArrayList;
import java.util.List;

/**
 * What's still inside the app, declared for the map of the build (ModuleMap) as modules declare
 * themselves. A part leaves this list when it becomes a module.
 */
final class AppParts {
    private AppParts() {}

    static List<Part> all(Context c, boolean light) {
        List<Part> p = new ArrayList<>();
        p.add(Part.source("screen", "Screen", Part.PICTURE));

        return p;
    }

}
