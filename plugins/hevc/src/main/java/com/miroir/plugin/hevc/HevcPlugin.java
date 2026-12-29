package com.miroir.plugin.hevc;

import com.miroir.core.Module;
import com.miroir.core.Plugin;
import com.miroir.core.PluginContext;

import java.util.Collections;
import java.util.List;

/** H.265 in the phone's hardware encoder, beside H.264. */
public final class HevcPlugin implements Plugin {
    @Override
    public List<Module> modules(PluginContext context) {
        return Collections.<Module>singletonList(new HevcCodec());
    }
}
