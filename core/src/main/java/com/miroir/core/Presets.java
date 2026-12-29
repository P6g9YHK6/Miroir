package com.miroir.core;

import java.util.List;

/** Ready-made settings the app offers on its start page, in order. */
public interface Presets extends Module {
    List<Preset> presets();
}
