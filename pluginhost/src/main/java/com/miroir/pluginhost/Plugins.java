package com.miroir.pluginhost;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.miroir.core.Module;
import com.miroir.core.Plugin;
import com.miroir.core.PluginContext;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Installs, checks, loads and removes plugins.
 *
 * <ul>
 * <li>Off until the user allows plugins, after a warning: a plugin runs inside Miroir with all its
 * permissions (screen, microphone, network).</li>
 * <li>A package comes from an https repository and must match the SHA-256 the repository lists,
 * signed with Ed25519. The key is pinned at the first install: an update signed with another is refused.</li>
 * <li>The official repository and a plugin's own repository can take versions back; the list is
 * fetched after each start and applies from the next.</li>
 * <li>Packages load once per process from a read-only file: installing, updating or removing one
 * applies after a restart, as a class loader can't be unloaded.</li>
 * </ul>
 */
public final class Plugins {
    private static final String TAG = "Plugins";
    /**
     * The official repository: the "plugins" release of the main repository, whose index.json and
     * packages CI replaces on each update (.github/workflows/plugins.yml). Listed only once the user
     * adds it, so nothing is fetched from it before that.
     */
    public static final String OFFICIAL_REPOSITORY = "https://github.com/P6g9YHK6/Miroir/releases/download/plugins/index.json";

    public static final String OFFICIAL_KEY = "iMaA8jjta2j/t9CpxdvSjzgTxlqwfIl/ysAOkRThnc8=";

    /** {@link #OFFICIAL_KEY}, which tests change */
    static String officialKey = OFFICIAL_KEY;

    private static final String STATE = "plugins", ENABLED = "enabled", INSTALLED = "installed",
        REPOSITORIES = "repositories", REVOKED = "revoked", OFFICIAL_OPT_IN = "official_opt_in";
    static final long MAX_PACKAGE = 32L << 20, MAX_INDEX = 2L << 20;

    /** Gets what's at an address, at most {@code max} bytes. */
    public interface Fetcher {
        byte[] get(String url, long max) throws IOException;
    }

    /** Opens a package's classes. */
    public interface Loader {
        ClassLoader open(File pkg, File codeCache, ClassLoader parent) throws Exception;
    }

    private static volatile Fetcher fetcher = Plugins::httpsGet;
    private static volatile Loader loader = (pkg, cache, parent) ->
        new dalvik.system.DexClassLoader(pkg.getPath(), cache.getPath(), null, parent);

    /** Loaded in this process, by plugin id */
    private static final Map<String, PluginManifest> loaded = new ConcurrentHashMap<>();
    private static final Map<String, String> errors = new ConcurrentHashMap<>();
    private static volatile List<Module> modules;

    private Plugins() {}

    /** For tests on a computer: files instead of https, jars instead of dex. */
    public static void use(Fetcher f, Loader l) {
        fetcher = f;
        loader = l;
    }

    /** For tests: as if the process started again. */
    public static synchronized void forget() {
        loaded.clear();
        errors.clear();
        modules = null;
    }

    /** One plugin, as installed. */
    public static final class Installed {
        public final String pluginId, name, versionName, author, publicKey, repository, file, sha256, signature;
        public final int versionCode;

        Installed(String pluginId, String name, int versionCode, String versionName, String author, String publicKey,
                  String repository, String file, String sha256, String signature) {
            this.pluginId = pluginId;
            this.name = name;
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.author = author;
            this.publicKey = publicKey;
            this.repository = repository;
            this.file = file;
            this.sha256 = sha256;
            this.signature = signature;
        }

        JSONObject json() throws JSONException {
            return new JSONObject().put("pluginId", pluginId).put("name", name).put("versionCode", versionCode)
                .put("versionName", versionName).put("author", author).put("publicKey", publicKey)
                .put("repository", repository).put("file", file).put("sha256", sha256).put("signature", signature);
        }

        static Installed of(JSONObject o) {
            return new Installed(o.optString("pluginId"), o.optString("name"), o.optInt("versionCode"),
                o.optString("versionName"), o.optString("author"), o.optString("publicKey"), o.optString("repository"),
                o.optString("file"), o.optString("sha256"), o.optString("signature"));
        }
    }

    private static SharedPreferences state(Context c) { return c.getSharedPreferences(STATE, Context.MODE_PRIVATE); }

    private static File dir(Context c) { return new File(c.getFilesDir(), "plugins"); }

    private static File codeCache(Context c, String pluginId) { return new File(new File(c.getCodeCacheDir(), "plugins"), pluginId); }

    // ---- Allowed or not ------------------------------------------------------------------

    public static boolean enabled(Context c) { return state(c).getBoolean(ENABLED, false); }

    /** Applies after a restart. Never from adb: any app can send the app's settings. */
    public static void enable(Context c, boolean on) {
        keepOfficialForEarlierUsers(c);
        state(c).edit().putBoolean(ENABLED, on).apply();
    }

    /**
     * The official repository used to be always there: whoever had allowed plugins by then keeps it.
     * Runs once, before anything can turn plugins on in this version.
     */
    static void keepOfficialForEarlierUsers(Context c) {
        SharedPreferences s = state(c);
        if (s.getBoolean(OFFICIAL_OPT_IN, false)) return;
        List<String> mine = strings(s.getString(REPOSITORIES, "[]"));
        if (enabled(c) && !mine.contains(OFFICIAL_REPOSITORY)) mine.add(0, OFFICIAL_REPOSITORY);
        s.edit().putString(REPOSITORIES, new JSONArray(mine).toString()).putBoolean(OFFICIAL_OPT_IN, true).apply();
    }

    // ---- Repositories ----------------------------------------------------------------------

    /** Those the user added, the official one first if it's there. */
    public static List<String> repositories(Context c) {
        keepOfficialForEarlierUsers(c);
        List<String> out = new ArrayList<>();
        List<String> mine = strings(state(c).getString(REPOSITORIES, "[]"));
        if (mine.contains(OFFICIAL_REPOSITORY)) out.add(OFFICIAL_REPOSITORY);
        for (String r : mine) if (!out.contains(r)) out.add(r);
        return out;
    }

    /** https only. */
    public static boolean addRepository(Context c, String url) {
        String u = url == null ? "" : url.trim();
        if (!u.regionMatches(true, 0, "https://", 0, 8) || u.length() <= 8) return false;
        List<String> mine = strings(state(c).getString(REPOSITORIES, "[]"));
        if (!mine.contains(u)) mine.add(u);
        state(c).edit().putString(REPOSITORIES, new JSONArray(mine).toString()).apply();
        return true;
    }

    public static void removeRepository(Context c, String url) {
        List<String> mine = strings(state(c).getString(REPOSITORIES, "[]"));
        mine.remove(url);
        state(c).edit().putString(REPOSITORIES, new JSONArray(mine).toString()).apply();
    }

    /** A repository's index; what it took back is kept, so an install checks it too. */
    public static PluginRepository fetch(Context c, String url) throws IOException, PluginException {
        PluginRepository r = PluginRepository.parse(url, new String(fetcher.get(url, MAX_INDEX), java.nio.charset.StandardCharsets.UTF_8));
        saveRevocations(c, url, r.revoked);
        return r;
    }

    // ---- Installed ---------------------------------------------------------------------------

    public static List<Installed> installed(Context c) {
        List<Installed> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(state(c).getString(INSTALLED, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) out.add(Installed.of(o));
            }
        } catch (JSONException e) {
            Log.w(TAG, "Installed plugins unreadable", e);
        }
        return out;
    }

    public static Installed installed(Context c, String pluginId) {
        for (Installed p : installed(c)) if (p.pluginId.equals(pluginId)) return p;
        return null;
    }

    @SuppressLint("ApplySharedPref")
    private static void save(Context c, List<Installed> list) throws PluginException {
        JSONArray a = new JSONArray();
        try {
            for (Installed p : list) a.put(p.json());
        } catch (JSONException e) {
            throw new PluginException("Can't save the plugin list", e);
        }
        // On disk before any restart
        state(c).edit().putString(INSTALLED, a.toString()).commit();
    }

    /** Downloads, checks and keeps a package: it's loaded from the next start. */
    public static void install(Context c, String repository, PluginRepository.Entry e) throws IOException, PluginException {
        install(c, repository, e, fetcher);
    }

    /** As above, the package got through {@code from}. */
    public static void install(Context c, String repository, PluginRepository.Entry e, Fetcher from) throws IOException, PluginException {
        if (!enabled(c)) throw new PluginException("Plugins aren't allowed");
        if (!e.compatible()) throw new PluginException("Needs a newer Miroir (plugin API " + e.apiVersion + ")");
        // The official repository's packages are all signed with the one key the app pins
        if (OFFICIAL_REPOSITORY.equals(repository) && (officialKey.isEmpty() || !officialKey.equals(e.publicKey))) {
            throw new PluginException("Not signed with the official repository's key");
        }
        Installed before = installed(c, e.pluginId);
        if (before != null && !before.publicKey.equals(e.publicKey)) throw new PluginException(KEY_CHANGED);
        PluginRepository.Revoked r = revocation(c, repository, e.pluginId, e.versionCode);
        if (r != null) throw new PluginException(revokedText(r));

        File dir = dir(c);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Can't make " + dir);
        File tmp = File.createTempFile("plugin-", ".tmp", dir);
        File target = new File(dir, e.pluginId + "-" + e.versionCode + ".miroir");
        try {
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                out.write(from.get(e.packageUrl, MAX_PACKAGE));
            }
            PluginPackage.verify(tmp, e.sha256, e.signature, e.publicKey);
            PluginManifest m = PluginPackage.readManifest(tmp);
            if (!m.pluginId.equals(e.pluginId) || m.versionCode != e.versionCode || !m.name.equals(e.name)
                || !m.author.equals(e.author)) throw new PluginException("The package doesn't match its listing");
            if (!m.compatible()) throw new PluginException("Needs a newer Miroir (plugin API " + m.apiVersion + ")");
            if (!PluginPackage.hasDex(tmp)) throw new PluginException("The package has no code for Android");
            commit(c, tmp, target, new Installed(e.pluginId, e.name, e.versionCode, e.versionName, e.author,
                e.publicKey, repository, target.getName(), e.sha256.toLowerCase(java.util.Locale.ROOT), e.signature));
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    public static final String KEY_CHANGED = "Signed with another key than the installed one: uninstall it first to trust the new signer";

    private static synchronized void commit(Context c, File tmp, File target, Installed p) throws IOException, PluginException {
        List<Installed> list = installed(c);
        Installed before = null;
        for (Installed i : list) if (i.pluginId.equals(p.pluginId)) before = i;
        if (before != null && !before.publicKey.equals(p.publicKey)) throw new PluginException(KEY_CHANGED);
        if (target.exists() && !target.delete()) throw new IOException("Can't replace " + target.getName());
        if (!tmp.renameTo(target)) throw new IOException("Can't keep the package");
        // Android 14 refuses to load code from a file the app can still write
        if (!target.setReadOnly()) throw new IOException("Can't make the package read-only");
        List<Installed> next = new ArrayList<>();
        for (Installed i : list) if (!i.pluginId.equals(p.pluginId)) next.add(i);
        next.add(p);
        save(c, next);
        if (before != null && !before.file.equals(target.getName())) {
            //noinspection ResultOfMethodCallIgnored
            new File(dir(c), before.file).delete();
        }
        deleteAll(codeCache(c, p.pluginId));
    }

    /** Its settings stay, so installing it again brings them back. Applies after a restart. */
    public static synchronized void uninstall(Context c, String pluginId) throws PluginException {
        List<Installed> list = installed(c), next = new ArrayList<>();
        Installed gone = null;
        for (Installed i : list) {
            if (i.pluginId.equals(pluginId)) gone = i;
            else next.add(i);
        }
        if (gone == null) return;
        save(c, next);
        //noinspection ResultOfMethodCallIgnored
        new File(dir(c), gone.file).delete();
        deleteAll(codeCache(c, pluginId));
    }

    // ---- Loading -------------------------------------------------------------------------------

    /**
     * Once per process: the modules of every installed plugin that checks out, none while plugins
     * aren't allowed. {@code taken}: the ids the app's own modules use; a plugin can't take one.
     * Never throws: a broken plugin is left out and its error kept for the plugin page.
     */
    public static synchronized List<Module> load(Context context, Collection<String> taken) {
        if (modules != null) return modules;
        Context c = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        List<Module> out = new ArrayList<>();
        if (enabled(c)) {
            Set<String> ids = new HashSet<>(taken);
            for (Installed p : installed(c)) {
                try {
                    List<Module> mine = load(c, p, ids);
                    for (Module m : mine) ids.add(m.id());
                    out.addAll(mine);
                } catch (Throwable e) {
                    // Plugins are code from elsewhere: linkage errors too
                    Log.e(TAG, "Plugin " + p.pluginId + " not loaded", e);
                    errors.put(p.pluginId, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                }
            }
            refreshRevocations(c);
        }
        modules = Collections.unmodifiableList(out);
        return modules;
    }

    private static List<Module> load(Context c, Installed p, Set<String> taken) throws Exception {
        File file = new File(dir(c), p.file);
        if (!file.isFile()) throw new PluginException("Its package is missing");
        // The file stays the one that was signed
        PluginPackage.verify(file, p.sha256, p.signature, p.publicKey);
        PluginManifest m = PluginPackage.readManifest(file);
        if (!m.pluginId.equals(p.pluginId) || m.versionCode != p.versionCode) throw new PluginException("The package doesn't match the installed plugin");
        PluginRepository.Revoked r = revocation(c, p.repository, p.pluginId, p.versionCode);
        if (r != null) throw new PluginException(revokedText(r));
        if (!m.compatible()) throw new PluginException("Needs a newer Miroir (plugin API " + m.apiVersion + ")");
        File cache = codeCache(c, p.pluginId);
        if (!cache.isDirectory() && !cache.mkdirs()) throw new IOException("Can't make " + cache);
        ClassLoader cl = loader.open(file, cache, Plugins.class.getClassLoader());
        Class<?> entry = Class.forName(m.entryClass, true, cl);
        if (!Plugin.class.isAssignableFrom(entry)) throw new PluginException(m.entryClass + " isn't a Plugin");
        Plugin plugin = (Plugin) entry.getDeclaredConstructor().newInstance();
        whole(file, cl);
        List<Module> mine = plugin.modules(new Ctx(c, m.pluginId));
        if (mine == null || mine.isEmpty()) throw new PluginException("It gave no modules");
        Set<String> own = new HashSet<>();
        for (Module mod : mine) {
            String id = mod == null ? null : mod.id();
            if (id == null || id.trim().isEmpty()) throw new PluginException("A module without an id");
            if (taken.contains(id) || !own.add(id)) throw new PluginException("Module id \"" + id + "\" is taken");
        }
        loaded.put(m.pluginId, m);
        errors.remove(m.pluginId);
        Log.i(TAG, "Loaded " + m.pluginId + " " + m.versionName);
        return mine;
    }

    /**
     * Refuses a package whose classes lack a method of an interface they implement: dexed without
     * core, or against an older one, they'd throw AbstractMethodError when the app calls them.
     */
    static void whole(File pkg, ClassLoader cl) throws IOException, PluginException {
        List<String> names = new ArrayList<>();
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(pkg)) {
            for (java.util.Enumeration<? extends java.util.zip.ZipEntry> e = z.entries(); e.hasMoreElements(); ) {
                String n = e.nextElement().getName();
                if (n.endsWith(".class") && !n.startsWith("META-INF/")) names.add(n.substring(0, n.length() - 6).replace('/', '.'));
            }
        }
        for (String n : names) {
            Class<?> k;
            try {
                k = Class.forName(n, false, cl);
            } catch (ClassNotFoundException | LinkageError e) {
                // A class for a newer Android than this one: never used here
                continue;
            }
            if (k.isInterface() || java.lang.reflect.Modifier.isAbstract(k.getModifiers())) continue;
            java.lang.reflect.Method[] methods;
            try {
                methods = k.getMethods();
            } catch (LinkageError e) {
                continue;
            }
            for (java.lang.reflect.Method method : methods) {
                if (java.lang.reflect.Modifier.isAbstract(method.getModifiers())) {
                    throw new PluginException("Built for another Miroir: " + k.getSimpleName() + " has no " + method.getName() + "()");
                }
            }
        }
    }

    public static boolean isLoaded(String pluginId) { return loaded.containsKey(pluginId); }

    /** Why it didn't load in this process, or null. */
    public static String error(String pluginId) { return errors.get(pluginId); }

    /** What a plugin gets: the app's strings by name. */
    static final class Ctx implements PluginContext {
        private final Context c;
        private final String id;

        Ctx(Context c, String id) {
            this.c = c;
            this.id = id;
        }

        @Override public String pluginId() { return id; }
        @Override public Context context() { return c; }

        @Override
        public String text(String name, Object... args) {
            return com.miroir.core.Words.get(c, name, args == null ? new Object[0] : args);
        }
    }

    // ---- Taken back ---------------------------------------------------------------------------

    private static Map<String, List<PluginRepository.Revoked>> revocations(Context c) {
        Map<String, List<PluginRepository.Revoked>> out = new LinkedHashMap<>();
        try {
            JSONObject o = new JSONObject(state(c).getString(REVOKED, "{}"));
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String repo = it.next();
                out.put(repo, PluginRepository.Revoked.list(o.optJSONArray(repo)));
            }
        } catch (JSONException e) {
            Log.w(TAG, "Revocations unreadable", e);
        }
        return out;
    }

    // The startup refresh and the plugins screen can both save at once
    static synchronized void saveRevocations(Context c, String repository, List<PluginRepository.Revoked> list) {
        try {
            JSONObject o = new JSONObject(state(c).getString(REVOKED, "{}"));
            JSONArray a = new JSONArray();
            for (PluginRepository.Revoked r : list) a.put(r.json());
            o.put(repository, a);
            state(c).edit().putString(REVOKED, o.toString()).apply();
        } catch (JSONException e) {
            Log.w(TAG, "Revocations not saved", e);
        }
    }

    /** The official repository takes back any plugin; another, only the plugins it gave. */
    static PluginRepository.Revoked revocation(Context c, String repository, String pluginId, int versionCode) {
        for (Map.Entry<String, List<PluginRepository.Revoked>> e : revocations(c).entrySet()) {
            if (!e.getKey().equals(OFFICIAL_REPOSITORY) && !e.getKey().equals(repository)) continue;
            for (PluginRepository.Revoked r : e.getValue()) if (r.covers(pluginId, versionCode)) return r;
        }
        return null;
    }

    private static String revokedText(PluginRepository.Revoked r) {
        return r.reason.isEmpty() ? "Taken back by its repository" : "Taken back by its repository: " + r.reason;
    }

    /** In the background: what the repositories took back, for the next start. */
    private static void refreshRevocations(Context c) {
        Set<String> repos = revocationSources(c);
        Thread t = new Thread(() -> refreshRevocations(c, repos), "Plugin revocations");
        t.setDaemon(true);
        t.start();
    }

    /** The official repository once added, and where each installed plugin came from. */
    static Set<String> revocationSources(Context c) {
        Set<String> repos = new HashSet<>();
        if (repositories(c).contains(OFFICIAL_REPOSITORY)) repos.add(OFFICIAL_REPOSITORY);
        for (Installed p : installed(c)) repos.add(p.repository);
        return repos;
    }

    /** Fetches each repository's list; one that can't be reached keeps its last list. */
    static void refreshRevocations(Context c, Collection<String> repos) {
        for (String url : repos) {
            try {
                fetch(c, url);
            } catch (Exception e) {
                Log.i(TAG, "No revocations from " + url + ": " + e.getMessage());
            }
        }
    }

    // ---- Network ---------------------------------------------------------------------------

    private static byte[] httpsGet(String url, long max) throws IOException {
        if (!url.regionMatches(true, 0, "https://", 0, 8)) throw new IOException("Only https");
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15_000);
        h.setReadTimeout(30_000);
        h.setInstanceFollowRedirects(true);
        try {
            int code = h.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            // A redirect may not leave https
            if (!"https".equalsIgnoreCase(h.getURL().getProtocol())) throw new IOException("Only https");
            if (h.getContentLength() > max) throw new IOException("Too large");
            try (InputStream in = h.getInputStream()) {
                return PluginPackage.read(in, max);
            }
        } finally {
            h.disconnect();
        }
    }

    private static void deleteAll(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteAll(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static List<String> strings(String json) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        } catch (JSONException e) {
            Log.w(TAG, "List unreadable", e);
        }
        return out;
    }
}
