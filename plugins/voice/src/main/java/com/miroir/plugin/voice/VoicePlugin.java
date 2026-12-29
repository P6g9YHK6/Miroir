package com.miroir.plugin.voice;

import com.miroir.core.Module;
import com.miroir.core.Plugin;
import com.miroir.core.PluginContext;

import java.util.Collections;
import java.util.List;

/** The voice changer, an audio mod. */
public final class VoicePlugin implements Plugin {
    @Override
    public List<Module> modules(PluginContext context) {
        return Collections.singletonList(new VoiceMod(context));
    }
}
