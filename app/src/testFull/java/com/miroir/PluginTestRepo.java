package com.miroir;

import android.content.Context;

import com.miroir.core.Module;
import com.miroir.pluginhost.PluginRepository;
import com.miroir.pluginhost.Plugins;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.util.List;

/** The test repository (pluginhost/build/test-repo) as an https one, its packages loaded as jars. */
final class PluginTestRepo {
    static final String URL = "https://test.invalid/index.json";

    private PluginTestRepo() {}

    static void use() {
        File dir = new File(System.getProperty("miroir.testRepo"));
        Plugins.forget();
        Plugins.use((url, max) -> Files.readAllBytes(new File(dir, url.substring(url.lastIndexOf('/') + 1)).toPath()),
            (pkg, cache, parent) -> new URLClassLoader(new URL[]{pkg.toURI().toURL()}, PluginTestRepo.class.getClassLoader()));
    }

    /** Allows plugins, installs {@code pluginId} after its checks, and starts as a new process would. */
    static List<Module> install(Context c, String pluginId) throws Exception {
        use();
        Plugins.enable(c, true);
        for (PluginRepository.Entry e : Plugins.fetch(c, URL).plugins) {
            if (e.pluginId.equals(pluginId)) {
                Plugins.install(c, URL, e);
                Plugins.forget();
                return AppModules.create(c);
            }
        }
        throw new AssertionError(pluginId + " isn't in the test repository");
    }

    static Module find(List<Module> modules, String id) {
        for (Module m : modules) if (m.id().equals(id)) return m;
        return null;
    }
}
