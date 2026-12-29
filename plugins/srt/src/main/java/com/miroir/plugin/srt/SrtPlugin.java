package com.miroir.plugin.srt;

import com.miroir.core.Module;
import com.miroir.core.Plugin;
import com.miroir.core.PluginContext;

import java.util.Arrays;
import java.util.List;

/** The SRT target, and MPEG-TS, the container it sends. */
public final class SrtPlugin implements Plugin {
    @Override
    public List<Module> modules(PluginContext context) {
        return Arrays.asList(new TsMuxer(), new SrtTarget(context));
    }
}
