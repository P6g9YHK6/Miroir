package com.miroir.pluginhost;

import com.miroir.core.Plugin;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A package's plugin.json. */
public final class PluginManifest {
    public static final String FILE_NAME = "plugin.json";
    private static final Pattern ID = Pattern.compile("[a-z0-9_]+(\\.[a-z0-9_]+)+");
    private static final Pattern API = Pattern.compile("(\\d+)\\.(\\d+)");

    public final String pluginId, name, versionName, apiVersion, author, entryClass, description;
    public final int versionCode;

    private PluginManifest(JSONObject o) throws PluginException {
        pluginId = required(o, "pluginId");
        name = required(o, "name");
        versionName = required(o, "versionName");
        apiVersion = required(o, "apiVersion");
        author = required(o, "author");
        entryClass = required(o, "entryClass");
        description = o.optString("description", "");
        versionCode = o.optInt("versionCode", 0);
        if (pluginId.length() > 128 || !ID.matcher(pluginId).matches()) throw new PluginException("Bad pluginId: " + pluginId);
        if (versionCode <= 0) throw new PluginException("versionCode must be above 0");
        if (!API.matcher(apiVersion).matches()) throw new PluginException("Bad apiVersion: " + apiVersion);
    }

    public static PluginManifest parse(String json) throws PluginException {
        try {
            return new PluginManifest(new JSONObject(json));
        } catch (JSONException e) {
            throw new PluginException("Bad " + FILE_NAME, e);
        }
    }

    /** Same major as the app's, and a minor no higher. */
    public static boolean compatible(String apiVersion) {
        Matcher m = API.matcher(apiVersion == null ? "" : apiVersion);
        if (!m.matches()) return false;
        try {
            return Integer.parseInt(m.group(1)) == Plugin.API_MAJOR && Integer.parseInt(m.group(2)) <= Plugin.API_MINOR;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public boolean compatible() { return compatible(apiVersion); }

    private static String required(JSONObject o, String key) throws PluginException {
        Object v = o.opt(key);
        if (!(v instanceof String) || ((String) v).trim().isEmpty()) throw new PluginException(FILE_NAME + " needs " + key);
        return (String) v;
    }
}
