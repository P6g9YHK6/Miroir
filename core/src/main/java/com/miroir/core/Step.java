package com.miroir.core;

import android.content.Context;

import java.util.Collections;
import java.util.List;

/**
 * One use of a mod in a composer's chain, with its own settings: the same mod can be in a chain
 * many times, each step set its own way. The composer page shows what a step offers below.
 */
public interface Step {
    /** Its settings in one line, as kept and as adb sends them; an unknown one is its default. */
    String value();

    void set(String value);

    /** Its settings in words, under its name. */
    String summary(Context c);

    /** The ways it can be set, by name; empty when it has none. */
    default List<String> picks(Context c) { return Collections.emptyList(); }

    /** Which of {@link #picks} it's set to, -1 for none. */
    default int picked() { return -1; }

    default void pick(int i) {}

    /** Words it shows, or null when it shows none. */
    default String words() { return null; }

    default void words(String words) {}

    /** The levels it's set with now (dB per band...), or null when it has none to set now. */
    default int[] levels() { return null; }

    default void levels(int[] levels) {}

    /** Each level's name, and the lowest and highest a level can be. */
    default String[] levelNames(Context c) { return new String[0]; }

    default int levelMin() { return -12; }

    default int levelMax() { return 12; }
}
