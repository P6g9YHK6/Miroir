package com.miroir.plugin.hello;

import com.miroir.core.Module;
import com.miroir.core.Plugin;
import com.miroir.core.PluginContext;

import java.util.Collections;
import java.util.List;

/** Named by entryClass in plugin.json: the app makes it, then adds its modules. */
public final class HelloPlugin implements Plugin {
    @Override
    public List<Module> modules(PluginContext context) {
        return Collections.singletonList(new HelloMod(context));
    }
}
