package com.miroir.core;

import android.content.Context;

/** A kind of mod: a composer adds as many of its steps as asked, anywhere in its chain. */
public interface ModKind<S extends Step> extends Module {
    /** A new step, with its default settings. */
    S step();

    /** Its name in the composer, in the phone's language. */
    default String name(Context c) { return label(); }

    /** What it does, in a line, or null. */
    default String hint(Context c) { return null; }
}
