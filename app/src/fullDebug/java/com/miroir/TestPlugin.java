package com.miroir;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.miroir.pluginhost.PluginRepository;
import com.miroir.pluginhost.Plugins;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * Debug builds only: installs a plugin from a repository copied onto the phone (index.json next to
 * the package), through the same checks as any install, for packages signed with the test key.
 * Applies from the next start, as any install.
 * adb shell am broadcast -n com.miroir.debug/com.miroir.TestPlugin --ez allow true
 * adb shell am broadcast -n com.miroir.debug/com.miroir.TestPlugin --es path DIR/com.miroir.plugin.hello-1.miroir
 * adb shell am broadcast -n com.miroir.debug/com.miroir.TestPlugin --es uninstall com.miroir.plugin.hello   (or all)
 * The result line says "ok" or why not.
 */
public final class TestPlugin extends BroadcastReceiver {
    /** plugins/test-key.txt's public key: never in a release build */
    static final String TEST_KEY = "jx+Tiqa2uhv6iucwU0q2CCXbJY7PmOvJIeyoGnaFxrs=";

    @Override public void onReceive(Context context, Intent intent) {
        Context c = context.getApplicationContext();
        PendingResult done = goAsync();
        new Thread(() -> {
            String result = answer(c, intent);
            done.setResult("ok".equals(result) ? 0 : 1, result, null);
            done.finish();
        }, "TestPlugin").start();
    }

    /** "ok", or why not */
    static String answer(Context c, Intent intent) {
        try {
            return run(c, intent);
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        }
    }

    private static String run(Context c, Intent intent) throws Exception {
        if (intent.hasExtra("allow")) Plugins.enable(c, intent.getBooleanExtra("allow", false));
        String gone = intent.getStringExtra("uninstall");
        if (gone != null) {
            for (Plugins.Installed p : Plugins.installed(c)) {
                if (gone.equals("all") || gone.equals(p.pluginId)) Plugins.uninstall(c, p.pluginId);
            }
        }
        String path = intent.getStringExtra("path");
        if (path != null) {
            File pkg = new File(path), index = new File(pkg.getParentFile(), "index.json");
            String url = index.toURI().toString();
            PluginRepository repo = PluginRepository.parse(url, new String(read(index, 2 << 20), StandardCharsets.UTF_8));
            PluginRepository.Entry entry = null;
            for (PluginRepository.Entry e : repo.plugins) if (e.packageUrl.equals(pkg.toURI().toString())) entry = e;
            if (entry == null) return pkg.getName() + " isn't in " + index;
            if (!TEST_KEY.equals(entry.publicKey)) return "Not signed with the test key";
            Plugins.install(c, url, entry, (u, max) -> read(new File(java.net.URI.create(u)), max));
        }
        return "ok";
    }

    /** At most {@code max} bytes, as the app's fetcher takes them (java.nio.file is API 26) */
    private static byte[] read(File f, long max) throws java.io.IOException {
        if (f.length() > max) throw new java.io.IOException(f.getName() + " is too big");
        byte[] b = new byte[(int) f.length()];
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
            in.readFully(b);
        }
        return b;
    }
}
