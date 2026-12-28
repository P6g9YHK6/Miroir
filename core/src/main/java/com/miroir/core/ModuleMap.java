package com.miroir.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The map of a build, drawn from what its parts declare: sources, mods, codecs, formats with their
 * addresses, targets, and what each target works with. One SVG for the README and the site, which
 * adds hovering. Modules have a solid outline, parts still in the app a dashed one.
 */
public final class ModuleMap {
    private static final String[] COLUMNS = {"Sources", "Mods", "Codecs", "Formats", "Targets", "Works with"};
    private static final int USES = 5;
    private static final int BOX_H = 44, GAP = 14, TOP = 50, PAD = 20, COL_GAP = 64;

    /** A box once laid out; uses (column 5) are boxes too, merged by name. */
    private static final class Box {
        final String id, label, note;
        final int col;
        final boolean module, path;
        /** Sound codecs sit below the picture ones, so sound's lines pass under the mods */
        boolean sound;
        double x, y, w;

        Box(String id, String label, String note, int col, boolean module, boolean path) {
            this.id = id;
            this.label = label;
            this.note = note;
            this.col = col;
            this.module = module;
            this.path = path;
        }
    }

    private static final class Edge {
        final Box a, b;
        final boolean dotted;

        Edge(Box a, Box b, boolean dotted) {
            this.a = a;
            this.b = b;
            this.dotted = dotted;
        }
    }

    private final List<List<Box>> cols = new ArrayList<>();
    private final List<Edge> edges = new ArrayList<>();

    /** Whether the build answers a path: Light leaves some out. */
    public interface Served { boolean has(String path); }

    public ModuleMap(List<Part> parts, Served served) {
        for (int i = 0; i < COLUMNS.length; i++) cols.add(new ArrayList<>());
        Map<String, Part> byId = new LinkedHashMap<>();
        for (Part p : parts) byId.put(p.id, p);

        // Formats: the paths this build answers, and what they carry
        Map<String, Set<String>> carried = new LinkedHashMap<>();
        Map<String, List<String>> paths = new HashMap<>();
        for (Part p : parts) {
            if (p.kind != Part.Kind.FORMAT) continue;
            Set<String> c = new LinkedHashSet<>();
            List<String> ps = new ArrayList<>();
            for (Map.Entry<String, List<String>> e : p.paths.entrySet()) {
                if (!served.has(e.getKey())) continue;
                ps.add(e.getKey());
                c.addAll(e.getValue());
            }
            if (!ps.isEmpty()) { carried.put(p.id, c); paths.put(p.id, ps); }
        }
        // Targets: the formats left
        Map<String, Map<String, List<String>>> plays = new LinkedHashMap<>();
        for (Part p : parts) {
            if (p.kind != Part.Kind.TARGET) continue;
            Map<String, List<String>> m = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> e : p.plays.entrySet()) {
                if (carried.containsKey(e.getKey())) m.put(e.getKey(), e.getValue());
            }
            if (!m.isEmpty()) plays.put(p.id, m);
        }
        // A format no target plays, then a codec no format carries, isn't part of the build
        Set<String> played = new LinkedHashSet<>();
        for (Map<String, List<String>> m : plays.values()) played.addAll(m.keySet());
        carried.keySet().retainAll(played);
        Set<String> codecs = new LinkedHashSet<>();
        for (Set<String> c : carried.values()) codecs.addAll(c);
        codecs.retainAll(byId.keySet());
        boolean picture = false, sound = false;
        for (String c : codecs) {
            if (Part.PICTURE.equals(byId.get(c).media)) picture = true; else sound = true;
        }

        Map<String, Box> boxes = new HashMap<>();
        for (Part p : parts) {
            Box b = null;
            switch (p.kind) {
                case SOURCE:
                    if (Part.PICTURE.equals(p.media) ? picture : sound) b = new Box(p.id, p.label, "", 0, p.module, false);
                    break;
                case MOD:
                    if (Part.PICTURE.equals(p.media) ? picture : sound) b = new Box(p.id, p.label, "", 1, p.module, false);
                    break;
                case CODEC:
                    if (codecs.contains(p.id)) {
                        b = new Box(p.id, p.label, "", 2, p.module, false);
                        b.sound = Part.SOUND.equals(p.media);
                    }
                    break;
                case FORMAT:
                    if (carried.containsKey(p.id)) b = new Box(p.id, p.label, String.join(" ", paths.get(p.id)), 3, p.module, true);
                    break;
                case TARGET:
                    if (plays.containsKey(p.id)) b = new Box(p.id, p.label, playsText(plays.get(p.id), byId), 4, p.module, false);
                    break;
            }
            if (b == null) continue;
            boxes.put(b.id, b);
            cols.get(b.col).add(b);
        }

        // Edges, in the order they flow
        // A source goes through the mods of its own kind (picture or sound) when there are any, else to the codecs
        List<Box> mods = cols.get(1);
        for (Box s : cols.get(0)) {
            String media = byId.get(s.id).media;
            boolean modded = false;
            for (Box m : mods) {
                if (!media.equals(byId.get(m.id).media)) continue;
                edges.add(new Edge(s, m, false));
                modded = true;
            }
            if (modded) continue;
            for (Box c : cols.get(2)) {
                if (byId.get(c.id).media.equals(media)) edges.add(new Edge(s, c, false));
            }
        }
        for (Box m : mods) {
            for (Box c : cols.get(2)) if (byId.get(c.id).media.equals(byId.get(m.id).media)) edges.add(new Edge(m, c, false));
        }
        for (Box c : cols.get(2)) {
            for (Box f : cols.get(3)) if (carried.get(f.id).contains(c.id)) edges.add(new Edge(c, f, false));
        }
        for (Box f : cols.get(3)) {
            for (Box t : cols.get(4)) if (plays.get(t.id).containsKey(f.id)) edges.add(new Edge(f, t, false));
        }
        Map<String, Box> uses = new LinkedHashMap<>();
        for (Box t : cols.get(4)) {
            for (Part.Use u : byId.get(t.id).uses) {
                Box b = uses.get(u.label);
                if (b == null) {
                    b = new Box("use-" + slug(u.label), u.label, u.note, USES, true, false);
                    uses.put(u.label, b);
                    cols.get(USES).add(b);
                }
                edges.add(new Edge(t, b, !u.tested));
            }
        }
        for (int i = cols.size() - 1; i >= 0; i--) if (cols.get(i).isEmpty()) cols.remove(i);
        order();
        layout();
    }

    /** "MP4: H.264 + AAC" for one format, the formats' names for several */
    private static String playsText(Map<String, List<String>> plays, Map<String, Part> byId) {
        if (plays.size() > 1) {
            List<String> names = new ArrayList<>();
            for (String f : plays.keySet()) names.add(byId.get(f).label);
            return String.join(", ", names);
        }
        Map.Entry<String, List<String>> e = plays.entrySet().iterator().next();
        return byId.get(e.getKey()).label + ": " + codecText(e.getValue(), byId);
    }

    /** "H.264 + Opus or AAC": the picture's codecs, then the sound's, each a choice */
    static String codecText(List<String> codecs, Map<String, Part> byId) {
        List<String> pic = new ArrayList<>(), snd = new ArrayList<>();
        for (String c : codecs) {
            Part p = byId.get(c);
            if (p == null) continue;
            (Part.PICTURE.equals(p.media) ? pic : snd).add(p.label);
        }
        String v = String.join(" or ", pic), a = String.join(" or ", snd);
        return v.isEmpty() ? a : a.isEmpty() ? v : v + " + " + a;
    }

    // ---- Order: few crossings, by moving each box toward the boxes it's linked to ----

    private void order() {
        List<List<Box>> best = snapshot();
        int fewest = crossings();
        for (int round = 0; round < 6; round++) {
            for (int c = 1; c < cols.size(); c++) sortBy(c, true);
            for (int c = cols.size() - 2; c >= 1; c--) sortBy(c, false);
            int n = crossings();
            if (n < fewest) { fewest = n; best = snapshot(); }
        }
        for (int c = 0; c < cols.size(); c++) { cols.get(c).clear(); cols.get(c).addAll(best.get(c)); }
    }

    private List<List<Box>> snapshot() {
        List<List<Box>> s = new ArrayList<>();
        for (List<Box> c : cols) s.add(new ArrayList<>(c));
        return s;
    }

    /** Sorts column {@code c} by the mean place of its links on the left (or right); stable. */
    private void sortBy(int c, boolean left) {
        List<Box> col = cols.get(c);
        Map<Box, Double> at = new HashMap<>();
        for (int i = 0; i < col.size(); i++) {
            Box b = col.get(i);
            double sum = 0;
            int n = 0;
            for (Edge e : edges) {
                Box other = left ? (e.b == b ? e.a : null) : (e.a == b ? e.b : null);
                if (other == null) continue;
                List<Box> oc = colOf(other);
                sum += (oc.indexOf(other) + 0.5) / oc.size();
                n++;
            }
            at.put(b, (b.sound ? 1 : 0) + (n == 0 ? (i + 0.5) / col.size() : sum / n));
        }
        List<Box> sorted = new ArrayList<>(col);
        Collections.sort(sorted, (x, y) -> Double.compare(at.get(x), at.get(y)));
        col.clear();
        col.addAll(sorted);
    }

    private List<Box> colOf(Box b) {
        for (List<Box> c : cols) if (c.contains(b)) return c;
        throw new IllegalStateException(b.id);
    }

    private int crossings() {
        int n = 0;
        for (int i = 0; i < edges.size(); i++) {
            for (int j = i + 1; j < edges.size(); j++) {
                Edge e = edges.get(i), f = edges.get(j);
                List<Box> ea = colOf(e.a), fa = colOf(f.a), eb = colOf(e.b), fb = colOf(f.b);
                if (ea != fa || eb != fb) continue;
                int d1 = ea.indexOf(e.a) - fa.indexOf(f.a), d2 = eb.indexOf(e.b) - fb.indexOf(f.b);
                if ((long) d1 * d2 < 0) n++;
            }
        }
        return n;
    }

    // ---- Layout ----

    private double width, height;

    private void layout() {
        int rows = 0;
        for (List<Box> c : cols) rows = Math.max(rows, c.size());
        double x = PAD;
        for (List<Box> col : cols) {
            double w = 0;
            for (Box b : col) w = Math.max(w, Math.max(b.label.length() * 7.4, b.note.length() * (b.path ? 6.7 : 6.1)) + 26);
            w = Math.ceil(w);
            double block = col.size() * BOX_H + (col.size() - 1) * GAP;
            double top = TOP + (rows * BOX_H + (rows - 1) * GAP - block) / 2;
            for (int i = 0; i < col.size(); i++) {
                Box b = col.get(i);
                b.x = x;
                b.y = top + i * (BOX_H + GAP);
                b.w = w;
            }
            x += w + COL_GAP;
        }
        width = x - COL_GAP + PAD;
        height = TOP + rows * BOX_H + (rows - 1) * GAP + 46;
    }

    // ---- Drawing ----

    /** The SVG: themed for light and dark, with data-a/data-b on edges for the site's hovering. */
    public String svg(String title) {
        StringBuilder s = new StringBuilder();
        s.append(String.format(Locale.ROOT,
            "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 %d %d\" role=\"img\" aria-labelledby=\"map-title\" class=\"module-map\">\n",
            Math.round(width), Math.round(height)));
        s.append("<title id=\"map-title\">").append(esc(title)).append("</title>\n");
        s.append("<style>\n")
            .append(".module-map{--ink:#082f4a;--soft:#2b546d;--line:#6d8797;--mod:#0c6aba;--card:#ffffff;")
            .append("font-family:system-ui,-apple-system,'Segoe UI',Roboto,sans-serif}\n")
            .append("@media (prefers-color-scheme:dark){.module-map{--ink:#e6f1f6;--soft:#a9c3d3;--line:#7f9aab;--mod:#5aa9e6;--card:#0d2a40}}\n")
            .append(".module-map text{fill:var(--ink);font-size:13px}\n")
            .append(".module-map .h{font-weight:700;font-size:14px}\n")
            .append(".module-map .s{font-size:11px;fill:var(--soft)}\n")
            .append(".module-map .p{font-family:ui-monospace,Menlo,Consolas,monospace}\n")
            .append(".module-map rect{fill:var(--card);stroke:var(--soft);stroke-opacity:.6;stroke-width:1.3;stroke-dasharray:5 4}\n")
            .append(".module-map .m rect{stroke:var(--mod);stroke-opacity:1;stroke-width:1.8;stroke-dasharray:none}\n")
            .append(".module-map .u rect{stroke-dasharray:none;stroke-opacity:.35;fill-opacity:0}\n")
            .append(".module-map path{fill:none;stroke:var(--line);stroke-opacity:.75;stroke-width:1.2}\n")
            .append(".module-map path.d{stroke-dasharray:2 4}\n")
            .append(".module-map .a{fill:var(--line)}\n")
            .append("</style>\n");
        s.append("<defs><marker id=\"map-arrow\" viewBox=\"0 0 10 10\" refX=\"9\" refY=\"5\" markerWidth=\"6\" markerHeight=\"6\" orient=\"auto\">")
            .append("<path class=\"a\" d=\"M0 0L10 5L0 10z\" style=\"stroke:none\"/></marker></defs>\n");
        for (List<Box> col : cols) {
            Box b = col.get(0);
            s.append(String.format(Locale.ROOT, "<text class=\"h\" x=\"%.1f\" y=\"26\" text-anchor=\"middle\">%s</text>\n",
                b.x + b.w / 2, COLUMNS[b.col]));
        }
        for (Edge e : edges) {
            double x1 = e.a.x + e.a.w, y1 = e.a.y + BOX_H / 2.0, x2 = e.b.x - 2, y2 = e.b.y + BOX_H / 2.0, mx = (x1 + x2) / 2;
            s.append(String.format(Locale.ROOT,
                "<path%s data-a=\"%s\" data-b=\"%s\" d=\"M%.1f %.1fC%.1f %.1f %.1f %.1f %.1f %.1f\" marker-end=\"url(#map-arrow)\"/>\n",
                e.dotted ? " class=\"d\"" : "", e.a.id, e.b.id, x1, y1, mx, y1, mx, y2, x2, y2));
        }
        for (List<Box> col : cols) {
            for (Box b : col) {
                String cls = b.col == USES ? "u" : b.module ? "m" : "";
                s.append(String.format(Locale.ROOT, "<g class=\"%s\" data-k=\"%s\"><rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%d\" rx=\"9\"/>",
                    ("n " + cls).trim(), b.id, b.x, b.y, b.w, BOX_H));
                double cx = b.x + b.w / 2;
                if (b.note.isEmpty()) {
                    s.append(String.format(Locale.ROOT, "<text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\">%s</text>", cx, b.y + BOX_H / 2.0 + 4.5, esc(b.label)));
                } else {
                    s.append(String.format(Locale.ROOT, "<text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\">%s</text>", cx, b.y + 18, esc(b.label)));
                    s.append(String.format(Locale.ROOT, "<text class=\"%s\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\">%s</text>",
                        b.path ? "s p" : "s", cx, b.y + 34, esc(b.note)));
                }
                s.append("</g>\n");
            }
        }
        // Legend
        double ly = height - 18;
        s.append(String.format(Locale.ROOT,
            "<g class=\"n m\"><rect x=\"%d\" y=\"%.1f\" width=\"26\" height=\"14\" rx=\"4\"/></g><text class=\"s\" x=\"%d\" y=\"%.1f\">a module</text>\n",
            PAD, ly - 11, PAD + 34, ly));
        // The other two only while something is still in the app, or has no test
        int lx = PAD + 120;
        boolean inApp = false, untested = false;
        for (List<Box> col : cols) for (Box b : col) if (b.col != USES && !b.module) inApp = true;
        for (Edge e : edges) if (e.dotted) untested = true;
        if (inApp) {
            s.append(String.format(Locale.ROOT,
                "<g class=\"n\"><rect x=\"%d\" y=\"%.1f\" width=\"26\" height=\"14\" rx=\"4\"/></g><text class=\"s\" x=\"%d\" y=\"%.1f\">still inside the app</text>\n",
                lx, ly - 11, lx + 34, ly));
            lx += 170;
        }
        if (untested) {
            s.append(String.format(Locale.ROOT,
                "<path class=\"d\" d=\"M%d %.1fH%d\"/><text class=\"s\" x=\"%d\" y=\"%.1f\">no automated test plays it yet</text>\n",
                lx, ly - 4, lx + 26, lx + 34, ly));
        }
        s.append("</svg>\n");
        return s.toString();
    }

    private static String esc(String t) {
        return t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String slug(String t) {
        return t.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }
}
