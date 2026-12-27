package com.miroir.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Somewhere the stream goes: browsers, TVs, NVRs. */
public interface Target extends Module {
    /** The formats it plays, each with the codecs it takes in it (picture and sound). */
    Map<String, List<String>> plays();

    /** Its name in the app's "Where the stream goes", a string resource. */
    int title();

    /** The apps and devices it works with, for the map of the build. */
    default List<Part.Use> worksWith() { return new ArrayList<>(); }

    /** It can't work without the formats it plays. */
    @Override default List<String> needs() { return new ArrayList<>(plays().keySet()); }
}
