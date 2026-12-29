package com.miroir.core;

import java.util.List;

/**
 * What a plugin package starts from: plugin.json names the class ({@code entryClass}), the app
 * makes it with its public no-argument constructor and adds the modules it gives, once per process.
 * Once added they are modules like any other.
 */
public interface Plugin {
    /** A plugin built for another major version isn't loaded. */
    int API_MAJOR = 1;
    /** Minor versions only add: a plugin built for minor n loads in any app with minor n or above. */
    int API_MINOR = 0;

    /** Its modules, each with an id no other module has. */
    List<Module> modules(PluginContext context);
}
