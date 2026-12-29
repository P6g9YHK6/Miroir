package com.miroir;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;

import com.miroir.pluginhost.Plugins;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** The device tests' plugin installs: the test repository copied onto the phone. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TestPluginTest {
    private static final String HELLO = "com.miroir.plugin.hello";

    @After
    public void tearDown() { Plugins.forget(); }

    private static File copyRepo(Context c) throws Exception {
        File from = new File(System.getProperty("miroir.testRepo")), to = new File(c.getCacheDir(), "test-plugins");
        assertTrue(to.isDirectory() || to.mkdirs());
        for (File f : from.listFiles()) Files.copy(f.toPath(), new File(to, f.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING);
        return to;
    }

    private static Intent broadcast() { return new Intent(); }

    @Test
    public void installsThroughTheChecksAndUninstalls() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        File repo = copyRepo(c);
        String pkg = new File(repo, HELLO + "-1.miroir").getPath();

        assertEquals("Plugins aren't allowed", TestPlugin.answer(c, broadcast().putExtra("path", pkg)));
        assertEquals("ok", TestPlugin.answer(c, broadcast().putExtra("allow", true).putExtra("path", pkg)));
        Plugins.Installed p = Plugins.installed(c, HELLO);
        assertNotNull(p);
        assertEquals(TestPlugin.TEST_KEY, p.publicKey);
        assertFalse(new File(new File(c.getFilesDir(), "plugins"), p.file).canWrite());

        // A package changed after signing
        File bad = new File(repo, HELLO + "-1.miroir");
        bad.setWritable(true);
        Files.write(bad.toPath(), "not a plugin".getBytes(StandardCharsets.UTF_8));
        assertEquals("ok", TestPlugin.answer(c, broadcast().putExtra("uninstall", "all")));
        assertNull(Plugins.installed(c, HELLO));
        assertFalse("ok".equals(TestPlugin.answer(c, broadcast().putExtra("path", pkg))));
        assertNull(Plugins.installed(c, HELLO));
    }

    @Test
    public void onlyTheTestKey() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        File repo = copyRepo(c);
        File index = new File(repo, "index.json");
        String json = new String(Files.readAllBytes(index.toPath()), StandardCharsets.UTF_8);
        // Another key, valid in form: refused before the package is read
        Files.write(index.toPath(), json.replace(TestPlugin.TEST_KEY, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=").getBytes(StandardCharsets.UTF_8));
        assertEquals("Not signed with the test key",
            TestPlugin.answer(c, broadcast().putExtra("allow", true).putExtra("path", new File(repo, HELLO + "-1.miroir").getPath())));
    }
}
