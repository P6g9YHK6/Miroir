package com.miroir.plugin.pixelate;

import com.miroir.core.Module;
import com.miroir.core.Plugin;
import com.miroir.core.PluginContext;

import java.util.Collections;
import java.util.List;

/** Pixelate, a video mod that only supplies a shader to the app's effects. */
public final class PixelatePlugin implements Plugin {
    @Override
    public List<Module> modules(PluginContext context) {
        return Collections.singletonList(new PixelateMod(context));
    }
}
