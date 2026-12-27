package com.miroir;

import com.miroir.core.Module;
import com.miroir.opus.OpusCodec;

import java.util.Collections;
import java.util.List;

/** The modules Miroir Light is built with. */
final class AppModules {
    private AppModules() {}

    static List<Module> create() {
        return Collections.singletonList(new OpusCodec());
    }
}
