package com.miroir;

import com.miroir.core.TvFinder;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** One list of TVs from every TV target's finder: a TV found by several targets plays over the first. */
final class TvList {
    static final class Item {
        /** The target's place in the list given to {@link #merge} */
        final int target;
        final TvFinder.Tv tv;
        Item(int target, TvFinder.Tv tv) { this.target = target; this.tv = tv; }
    }

    private TvList() {}

    /** {@code found} holds each target's TVs, the preferred target first. Sorted by name, then host. */
    static List<Item> merge(List<List<TvFinder.Tv>> found) {
        List<Item> out = new ArrayList<>();
        Set<String> hosts = new HashSet<>();
        for (int t = 0; t < found.size(); t++) {
            Set<String> mine = new HashSet<>();
            List<TvFinder.Tv> tvs = found.get(t);
            if (tvs == null) continue;
            for (TvFinder.Tv tv : tvs) {
                String host = hostOf(tv.key);
                if (hosts.contains(host)) continue;
                mine.add(host);
                out.add(new Item(t, tv));
            }
            hosts.addAll(mine);
        }
        Collections.sort(out, (a, b) -> {
            int c = String.CASE_INSENSITIVE_ORDER.compare(name(a), name(b));
            if (c != 0) return c;
            c = hostOf(a.tv.key).compareTo(hostOf(b.tv.key));
            return c != 0 ? c : Integer.compare(a.target, b.target);
        });
        return out;
    }

    /** A Cast TV's key is its address, a DLNA TV's a URL on it */
    static String hostOf(String key) {
        if (key == null) return "";
        if (key.contains("://")) {
            try {
                String h = new URI(key).getHost();
                if (h != null) return strip(h);
            } catch (Exception ignored) {}
        }
        return strip(key);
    }

    private static String strip(String h) {
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        return h.toLowerCase(Locale.ROOT);
    }

    private static String name(Item i) { return i.tv.name != null ? i.tv.name : ""; }
}
