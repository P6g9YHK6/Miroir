package com.miroir.pluginhost;

import android.content.Context;

import com.miroir.core.Module;
import com.miroir.core.VideoMod;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.RandomAccessFile;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PluginsTest {
    static final String REPO = "https://test.invalid/index.json";
    private final Context c = RuntimeEnvironment.getApplication();
    /** What the fake network serves for each address, from the test repository unless changed */
    private byte[] served;
    /** The repository takes Hello back */
    private volatile boolean revoke;

    static File repo() { return new File(System.getProperty("miroir.testRepo")); }

    @Before
    public void setUp() {
        Plugins.forget();
        served = null;
        revoke = false;
        // https addresses served from the test repository; jars loaded as the phone loads dex
        Plugins.use((url, max) -> {
            String name = url.substring(url.lastIndexOf('/') + 1);
            if (served != null && name.endsWith(".miroir")) return served;
            if (revoke && name.equals("index.json")) {
                try {
                    JSONObject index = new JSONObject(new String(Files.readAllBytes(new File(repo(), name).toPath()), "UTF-8"));
                    index.put("revoked", new JSONArray().put(new JSONObject().put("pluginId", "com.miroir.plugin.hello")
                        .put("maxVersionCode", 1).put("reason", "broken")));
                    return index.toString().getBytes("UTF-8");
                } catch (org.json.JSONException e) {
                    throw new java.io.IOException(e);
                }
            }
            return Files.readAllBytes(new File(repo(), name).toPath());
        }, (pkg, cache, parent) -> new URLClassLoader(new URL[]{pkg.toURI().toURL()}, getClass().getClassLoader()));
    }

    @After
    public void tearDown() {
        Plugins.forget();
        Plugins.officialKey = Plugins.OFFICIAL_KEY;
    }

    private PluginRepository.Entry hello() throws Exception {
        for (PluginRepository.Entry e : Plugins.fetch(c, REPO).plugins) if (e.pluginId.equals("com.miroir.plugin.hello")) return e;
        throw new AssertionError("No Hello in the test repository");
    }

    /** The test repository's index with one change to Hello's entry */
    private PluginRepository.Entry helloWith(String key, Object value) throws Exception {
        JSONObject index = new JSONObject(new String(Files.readAllBytes(new File(repo(), "index.json").toPath()), "UTF-8"));
        JSONArray plugins = index.getJSONArray("plugins");
        for (int i = 0; i < plugins.length(); i++) {
            JSONObject e = plugins.getJSONObject(i);
            if (e.getString("pluginId").equals("com.miroir.plugin.hello")) e.put(key, value);
        }
        return PluginRepository.parse(REPO, index.toString()).plugins.get(0);
    }

    private List<Module> start() {
        Plugins.forget();
        return Plugins.load(c, Collections.singletonList("text"));
    }

    @Test
    public void installsChecksAndLoadsHello() throws Exception {
        Plugins.enable(c, true);
        Plugins.install(c, REPO, hello());
        assertNotNull(Plugins.installed(c, "com.miroir.plugin.hello"));
        List<Module> loaded = start();
        assertEquals(1, loaded.size());
        assertEquals("hello", loaded.get(0).id());
        assertTrue(loaded.get(0) instanceof VideoMod);
        assertTrue(Plugins.isLoaded("com.miroir.plugin.hello"));
        // Kept read-only, as Android 14 asks of code
        assertFalse(new File(new File(c.getFilesDir(), "plugins"), "com.miroir.plugin.hello-1.miroir").canWrite());
    }

    @Test
    public void theOfficialRepositoryTakesOnlyItsPinnedKey() throws Exception {
        Plugins.enable(c, true);
        PluginRepository.Entry e = hello();
        // No key pinned yet: nothing from it
        try {
            Plugins.install(c, Plugins.OFFICIAL_REPOSITORY, e);
            fail("Installed with no official key");
        } catch (PluginException expected) {
            assertEquals("Not signed with the official repository's key", expected.getMessage());
        }
        Plugins.officialKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
        try {
            Plugins.install(c, Plugins.OFFICIAL_REPOSITORY, e);
            fail("Installed with another key");
        } catch (PluginException expected) {
            // Signed with the test key
        }
        Plugins.officialKey = e.publicKey;
        Plugins.install(c, Plugins.OFFICIAL_REPOSITORY, e);
        assertNotNull(Plugins.installed(c, "com.miroir.plugin.hello"));
    }

    @Test
    public void nothingUntilAllowed() throws Exception {
        try {
            Plugins.install(c, REPO, hello());
            fail("Installed while plugins aren't allowed");
        } catch (PluginException expected) {
            // Off by default
        }
        Plugins.enable(c, true);
        Plugins.install(c, REPO, hello());
        Plugins.enable(c, false);
        assertTrue(start().isEmpty());
    }

    @Test
    public void aChangedPackageIsRefused() throws Exception {
        Plugins.enable(c, true);
        byte[] b = Files.readAllBytes(new File(repo(), "com.miroir.plugin.hello-1.miroir").toPath());
        b[b.length / 2] ^= 1;
        served = b;
        try {
            Plugins.install(c, REPO, hello());
            fail("A changed package was installed");
        } catch (PluginException expected) {
            assertNull(Plugins.installed(c, "com.miroir.plugin.hello"));
        }
    }

    @Test
    public void aSignatureByAnotherKeyIsRefused() throws Exception {
        Plugins.enable(c, true);
        byte[] sig = java.util.Base64.getDecoder().decode(hello().signature);
        sig[5] ^= 1;
        try {
            Plugins.install(c, REPO, helloWith("signature", java.util.Base64.getEncoder().encodeToString(sig)));
            fail("A bad signature was accepted");
        } catch (PluginException expected) {
            assertEquals("The package's signature is wrong", expected.getMessage());
        }
    }

    @Test
    public void theFirstKeyStaysPinned() throws Exception {
        Plugins.enable(c, true);
        Plugins.install(c, REPO, hello());
        try {
            Plugins.install(c, REPO, helloWith("publicKey", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="));
            fail("An update by another key was accepted");
        } catch (PluginException expected) {
            assertEquals(Plugins.KEY_CHANGED, expected.getMessage());
        }
    }

    @Test
    public void aTakenBackVersionIsNeitherInstalledNorLoaded() throws Exception {
        Plugins.enable(c, true);
        PluginRepository.Entry hello = hello();
        Plugins.install(c, REPO, hello);
        revoke = true;
        Plugins.fetch(c, REPO);
        assertTrue(start().isEmpty());
        assertTrue(Plugins.error("com.miroir.plugin.hello").contains("broken"));
        try {
            Plugins.install(c, REPO, hello);
            fail("A taken back version was installed");
        } catch (PluginException expected) {
            // From the saved list
        }
    }

    @Test
    public void aPluginCantTakeAnIdInUse() throws Exception {
        Plugins.enable(c, true);
        Plugins.install(c, REPO, hello());
        Plugins.forget();
        assertTrue(Plugins.load(c, Collections.singletonList("hello")).isEmpty());
        assertTrue(Plugins.error("com.miroir.plugin.hello").contains("taken"));
    }

    @Test
    public void aPackageChangedOnThePhoneIsntLoaded() throws Exception {
        Plugins.enable(c, true);
        Plugins.install(c, REPO, hello());
        File f = new File(new File(c.getFilesDir(), "plugins"), "com.miroir.plugin.hello-1.miroir");
        assertTrue(f.setWritable(true));
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
            r.seek(f.length() / 2);
            int b = r.read();
            r.seek(f.length() / 2);
            r.write(b ^ 1);
        }
        assertTrue(start().isEmpty());
        assertNotNull(Plugins.error("com.miroir.plugin.hello"));
    }

    @Test
    public void uninstallingAppliesWithTheNextStart() throws Exception {
        Plugins.enable(c, true);
        Plugins.install(c, REPO, hello());
        assertEquals(1, start().size());
        Plugins.uninstall(c, "com.miroir.plugin.hello");
        // This process keeps it
        assertEquals(1, Plugins.load(c, Collections.emptyList()).size());
        assertTrue(start().isEmpty());
    }

    @Test
    public void repositoriesAreHttpsAndStartEmpty() {
        Plugins.enable(c, true);
        assertTrue(Plugins.repositories(c).isEmpty());
        assertFalse(Plugins.addRepository(c, "http://example.com/index.json"));
        assertTrue(Plugins.addRepository(c, REPO));
        assertEquals(Collections.singletonList(REPO), Plugins.repositories(c));
        Plugins.removeRepository(c, REPO);
        assertTrue(Plugins.repositories(c).isEmpty());
    }

    @Test
    public void theOfficialOneIsAddedInATapListedFirstAndRemovable() {
        Plugins.enable(c, true);
        Plugins.addRepository(c, REPO);
        Plugins.addRepository(c, Plugins.OFFICIAL_REPOSITORY);
        assertEquals(java.util.Arrays.asList(Plugins.OFFICIAL_REPOSITORY, REPO), Plugins.repositories(c));
        Plugins.removeRepository(c, Plugins.OFFICIAL_REPOSITORY);
        assertEquals(Collections.singletonList(REPO), Plugins.repositories(c));
    }

    @Test
    public void whoAllowedPluginsBeforeKeepsTheOfficialOne() {
        // Written as an earlier version left it
        c.getSharedPreferences("plugins", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit();
        assertEquals(Collections.singletonList(Plugins.OFFICIAL_REPOSITORY), Plugins.repositories(c));
        // Once only: removing it sticks
        Plugins.removeRepository(c, Plugins.OFFICIAL_REPOSITORY);
        assertTrue(Plugins.repositories(c).isEmpty());
    }

    @Test
    public void theOfficialOneIsntAskedForTakeBacksUntilAdded() throws Exception {
        Plugins.enable(c, true);
        assertFalse(Plugins.revocationSources(c).contains(Plugins.OFFICIAL_REPOSITORY));
        Plugins.install(c, REPO, hello());
        assertEquals(Collections.singleton(REPO), Plugins.revocationSources(c));
        Plugins.addRepository(c, Plugins.OFFICIAL_REPOSITORY);
        assertTrue(Plugins.revocationSources(c).contains(Plugins.OFFICIAL_REPOSITORY));
    }

    @Test
    public void theTestRepositorySignsEveryPackage() throws Exception {
        for (PluginRepository.Entry e : Plugins.fetch(c, REPO).plugins) {
            File f = new File(repo(), e.packageUrl.substring(e.packageUrl.lastIndexOf('/') + 1));
            PluginPackage.verify(f, e.sha256, e.signature, e.publicKey);
            assertTrue(PluginPackage.hasDex(f));
            assertEquals(e.pluginId, PluginPackage.readManifest(f).pluginId);
        }
    }


    @Test
    public void revocationsSavedAtOnceAllStay() throws Exception {
        Thread[] t = new Thread[8];
        for (int i = 0; i < t.length; i++) {
            String repo = "https://repo" + i + ".example/";
            t[i] = new Thread(() -> Plugins.saveRevocations(c, repo,
                Collections.singletonList(new PluginRepository.Revoked("p", 5, "bad"))));
        }
        for (Thread x : t) x.start();
        for (Thread x : t) x.join();
        for (int i = 0; i < t.length; i++) {
            assertNotNull(Plugins.revocation(c, "https://repo" + i + ".example/", "p", 3));
        }
    }
}
