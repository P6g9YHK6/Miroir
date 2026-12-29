package com.miroir.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Somewhere the stream goes: browsers, TVs, NVRs. */
public interface Target extends Module {
    /** The formats it plays, each with the codecs it takes in it (picture and sound). */
    Map<String, List<String>> plays();

    /** Its name in the app's "Where the stream goes" (see {@link Words}). */
    String title(android.content.Context c);

    /** The apps and devices it works with, for the map of the build. */
    default List<Part.Use> worksWith() { return new ArrayList<>(); }

    /** Its viewers go through {@link Access} (PIN, login); a target with its own way in doesn't. */
    default boolean throughAccess() { return true; }

    /** Its viewers may control the phone, through {@link Control}. */
    default boolean controls() { return false; }

    /** It can't work without the formats it plays. */
    @Override default List<String> needs() { return new ArrayList<>(plays().keySet()); }
}
