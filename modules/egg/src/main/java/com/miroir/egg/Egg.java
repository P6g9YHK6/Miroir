package com.miroir.egg;

import com.miroir.core.AppFeature;

/** Hidden: a module like the others, kept off the map. */
public final class Egg implements AppFeature {
    @Override public String id() { return "egg"; }
    @Override public String label() { return "egg"; }
    @Override public boolean onMap() { return false; }

    @Override
    public void decorate(String place, android.view.View view) {
        if ("version".equals(place)) Mist.hideIn(view);
    }
}
