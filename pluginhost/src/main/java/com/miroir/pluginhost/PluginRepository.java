package com.miroir.pluginhost;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A repository's index.json: the plugins it offers, each signed, and the versions it took back.
 *
 * <pre>
 * {"formatVersion": 1, "name": "...",
 *  "plugins": [{"pluginId", "name", "versionCode", "versionName", "apiVersion", "author",
 *               "package" (absolute, or next to index.json), "sha256", "signature", "publicKey",
 *               "description" (optional)}],
 *  "revoked": [{"pluginId", "maxVersionCode" (optional: all versions), "reason" (optional)}]}
 * </pre>
 */
public final class PluginRepository {
    public static final int FORMAT = 1;
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");

    public final String url, name;
    public final List<Entry> plugins;
    public final List<Revoked> revoked;

    private PluginRepository(String url, String name, List<Entry> plugins, List<Revoked> revoked) {
        this.url = url;
        this.name = name;
        this.plugins = plugins;
        this.revoked = revoked;
    }

    /** A broken entry is left out, not the whole repository. */
    public static PluginRepository parse(String url, String json) throws PluginException {
        try {
            JSONObject o = new JSONObject(json);
            if (o.optInt("formatVersion", -1) != FORMAT) throw new PluginException("Unknown repository format");
            List<Entry> plugins = new ArrayList<>();
            JSONArray a = o.optJSONArray("plugins");
            for (int i = 0; a != null && i < a.length(); i++) {
                Entry e = Entry.parse(url, a.optJSONObject(i));
                if (e != null) plugins.add(e);
            }
            return new PluginRepository(url, o.optString("name", url), Collections.unmodifiableList(plugins), Revoked.list(o.optJSONArray("revoked")));
        } catch (JSONException e) {
            throw new PluginException("Bad repository index", e);
        }
    }

    public static final class Entry {
        public final String pluginId, name, versionName, apiVersion, author, packageUrl, sha256, signature, publicKey, description;
        public final int versionCode;

        private Entry(JSONObject o, String packageUrl) {
            pluginId = o.optString("pluginId");
            name = o.optString("name");
            versionName = o.optString("versionName");
            apiVersion = o.optString("apiVersion");
            author = o.optString("author");
            sha256 = o.optString("sha256");
            signature = o.optString("signature");
            publicKey = o.optString("publicKey");
            description = o.optString("description", "");
            versionCode = o.optInt("versionCode", 0);
            this.packageUrl = packageUrl;
        }

        static Entry parse(String indexUrl, JSONObject o) {
            if (o == null) return null;
            try {
                String pkg = o.optString("package");
                if (pkg.isEmpty()) return null;
                Entry e = new Entry(o, URI.create(indexUrl).resolve(pkg).toString());
                if (e.pluginId.isEmpty() || e.name.isEmpty() || e.versionCode <= 0 || !SHA256.matcher(e.sha256).matches()
                    || !PluginPackage.isPublicKey(e.publicKey) || e.signature.isEmpty()) return null;
                return e;
            } catch (RuntimeException e) {
                return null;
            }
        }

        public boolean compatible() { return PluginManifest.compatible(apiVersion); }
    }

    /** A plugin taken back: every version up to {@link #maxVersionCode}, all of them when it's 0. */
    public static final class Revoked {
        public final String pluginId, reason;
        public final int maxVersionCode;

        Revoked(String pluginId, int maxVersionCode, String reason) {
            this.pluginId = pluginId;
            this.maxVersionCode = maxVersionCode;
            this.reason = reason;
        }

        public boolean covers(String id, int versionCode) {
            return pluginId.equals(id) && (maxVersionCode <= 0 || versionCode <= maxVersionCode);
        }

        static List<Revoked> list(JSONArray a) {
            List<Revoked> out = new ArrayList<>();
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || o.optString("pluginId").isEmpty()) continue;
                out.add(new Revoked(o.optString("pluginId"), o.optInt("maxVersionCode", 0), o.optString("reason", "")));
            }
            return Collections.unmodifiableList(out);
        }

        JSONObject json() throws JSONException {
            return new JSONObject().put("pluginId", pluginId).put("maxVersionCode", maxVersionCode).put("reason", reason);
        }
    }
}
