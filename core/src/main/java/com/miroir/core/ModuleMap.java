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
 * addresses, targets, Access after the targets that go through it, and what each target works
 * with. Around them: auto quality (in core) above, following the formats that report their
 * viewers' pace; the control lane below, from the targets that control the phone through Control
 * (in core) to the controllers; and the App frame naming the app's own modules. One SVG for the
 * README and the site, which adds hovering. Modules have a solid outline, parts still in the app a
 * dashed one.
 */
public final class ModuleMap {
    private static final String[] COLUMNS = {"Sources", "Mods", "Codecs", "Formats", "Targets", "Access", "Works with"};
    private static final int ACCESS = 5, USES = 6;
    private static final int BOX_H = 44, GAP = 14, TOP = 50, PAD = 20, COL_GAP = 64;
    /** Room above the boxes for auto quality, left of them for the control lane's curves, above all for the App label */
    private static final int AQ_BAND = 70, LANE = 30, APP_TOP = 24;

    /** A box once laid out; uses (column 5) are boxes too, merged by name. */
    private static final class Box {
        final String id, label, note;
        final int col;
        final boolean module, path;
        /** Sound codecs sit below the picture ones, so sound's lines pass under the mods */
        boolean sound;
        /** A composer: the kinds of mod it adds, whose test results are its own */
        String has = "";
        double x, y, w, h = BOX_H;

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
    /** Drawn as they are: Access's edges, which skip their crossings count */
    private final List<String> accessEdges = new ArrayList<>();
    /** Each target's own colour (t0, t1...), so its way to its apps can be followed */
    private final Map<Box, Integer> hue = new LinkedHashMap<>();
    private static final String[][] HUES = {
        {"#0f7b8a", "#4fc3cf"}, {"#c2185b", "#f06292"}, {"#2e7d32", "#7bc67e"}, {"#1565c0", "#64a8f0"},
        {"#8d6e00", "#e0b84a"}, {"#283593", "#9fa8da"}, {"#6d4c41", "#c8a99a"}, {"#37474f", "#b0bec5"},
        {"#827717", "#d4e157"}, {"#b71c1c", "#ef9a9a"}};
    /** Over the Access box: each target's way through it to the exit of each of its apps. */
    private final Map<String, Part> byId = new LinkedHashMap<>();
    /** The formats that report pace, the targets that control, the controllers, the app's modules */
    private final List<Box> paced = new ArrayList<>(), controlling = new ArrayList<>();
    private final List<Part> controllers = new ArrayList<>();
    private final List<String> app = new ArrayList<>();
    private Box access;

    /** Whether the build answers a path: Light leaves some out. */
    public interface Served { boolean has(String path); }

    public ModuleMap(List<Part> parts, Served served) {
        for (int i = 0; i < COLUMNS.length; i++) cols.add(new ArrayList<>());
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
        // The kinds each composer adds: one box for all of them, any number, any order
        Map<String, List<Part>> composed = new LinkedHashMap<>();
        for (Part p : parts) {
            Box b = null;
            switch (p.kind) {
                case SOURCE:
                    if (Part.PICTURE.equals(p.media) ? picture : sound) b = new Box(p.id, p.label, "", 0, p.module, false);
                    break;
                case MOD:
                    if (!(Part.PICTURE.equals(p.media) ? picture : sound)) break;
                    if (p.composer) {
                        if (!composed.containsKey(p.media)) composed.put(p.media, new ArrayList<>());
                        composed.get(p.media).add(p);
                    } else {
                        b = new Box(p.id, p.label, "", 1, p.module, false);
                    }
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
                case ACCESS:
                    b = access = new Box(p.id, p.label, p.note, ACCESS, p.module, false);
                    break;
                case CONTROLLER:
                    controllers.add(p);
                    break;
                case APP:
                    app.add(p.label);
                    break;
                default:
                    break;
            }
            if (b == null) continue;
            boxes.put(b.id, b);
            cols.get(b.col).add(b);
        }

        for (Map.Entry<String, List<Part>> e : composed.entrySet()) {
            boolean video = Part.PICTURE.equals(e.getKey());
            List<String> labels = new ArrayList<>(), ids = new ArrayList<>();
            for (Part p : e.getValue()) {
                labels.add(p.label);
                ids.add(p.id);
            }
            Box b = new Box(video ? "video-composer" : "audio-composer", video ? "Video composer" : "Audio composer",
                String.join(", ", labels), 1, true, false);
            b.has = String.join(" ", ids);
            boxes.put(b.id, b);
            // The picture's first, the sound's last, as their sources are
            if (video) cols.get(1).add(0, b); else cols.get(1).add(b);
            byId.put(b.id, Part.composed(b.id, b.label, e.getKey()));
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
        for (Box f : cols.get(3)) if (byId.get(f.id).pace) paced.add(f);
        boolean through = false;
        for (Box t : cols.get(4)) {
            if (byId.get(t.id).access) through = true;
            if (byId.get(t.id).controls) controlling.add(t);
        }
        if (access != null && !through) { cols.get(ACCESS).clear(); access = null; }
        // A controller acts on a source of this build, through targets that control
        for (int i = controllers.size() - 1; i >= 0; i--) {
            if (controlling.isEmpty() || boxes.get(controllers.get(i).drives) == null) controllers.remove(i);
        }
        for (int i = cols.size() - 1; i >= 0; i--) if (cols.get(i).isEmpty()) cols.remove(i);
        order();
        if (access != null) {
            // The targets with their own way in go first, so their lines pass over Access
            List<Box> tcol = null;
            for (List<Box> c : cols) if (!c.isEmpty() && c.get(0).col == 4) tcol = c;
            if (tcol != null) {
                List<Box> sorted = new ArrayList<>();
                for (Box t : tcol) if (!byId.get(t.id).access) sorted.add(t);
                for (Box t : tcol) if (byId.get(t.id).access) sorted.add(t);
                tcol.clear();
                tcol.addAll(sorted);
                // Their apps go first too, in their order, so their lines don't run behind Access
                List<Box> ucol = null;
                for (List<Box> c : cols) if (!c.isEmpty() && c.get(0).col == USES) ucol = c;
                if (ucol != null) {
                    Map<Box, Double> at = new HashMap<>();
                    for (int i = 0; i < ucol.size(); i++) {
                        Box u = ucol.get(i);
                        double k = 1000 + i;
                        for (Edge e : edges) if (e.b == u && !byId.get(e.a.id).access) k = Math.min(k, sorted.indexOf(e.a) + i / 1000.0);
                        at.put(u, k);
                    }
                    Collections.sort(ucol, (x, y) -> Double.compare(at.get(x), at.get(y)));
                }
            }
        }
        layout();
        // Colours in the order the targets are drawn, top to bottom
        List<Box> targets = new ArrayList<>();
        for (List<Box> c : cols) for (Box b : c) if (b.col == ACCESS - 1) targets.add(b);
        java.util.Collections.sort(targets, (x, y) -> Double.compare(x.y, y.y));
        for (Box t : targets) hue.put(t, hue.size() % HUES.length);
        if (access != null) routeAccess();
    }

    /** Targets that go through Access lead into it, and it leads to their apps: one line each. */
    private void routeAccess() {
        double top = Double.MAX_VALUE, bottom = 0;
        for (Edge e : edges) {
            if (e.b.col != USES || !byId.get(e.a.id).access) continue;
            // From its first target down past its last app, so the lines out of it run straight
            // and the targets above it keep a clear way over it
            top = Math.min(top, e.a.y);
            bottom = Math.max(bottom, Math.max(e.a.y, e.b.y) + BOX_H);
        }
        access.y = top;
        access.h = bottom - top;
        List<Box> into = new ArrayList<>();
        List<Edge> through = new ArrayList<>();
        for (int i = edges.size() - 1; i >= 0; i--) {
            Edge e = edges.get(i);
            if (e.b.col != USES || !byId.get(e.a.id).access) continue;
            edges.remove(i);
            if (!into.contains(e.a)) into.add(0, e.a);
            through.add(0, e);
        }
        for (Box t : into) {
            double y = t.y + BOX_H / 2.0;
            accessEdges.add(path(tone("", t), t.id, access.id, t.x + t.w, y, access.x - 2, y));
        }
        // Out of Access, one line per target and app in the target's colour, side by side where an
        // app has several: the colour says which target it is, so nothing crosses the box
        Map<Box, Integer> seen = new LinkedHashMap<>(), count = new LinkedHashMap<>();
        for (Edge e : through) count.put(e.b, count.containsKey(e.b) ? count.get(e.b) + 1 : 1);
        for (Edge e : through) {
            int k = seen.containsKey(e.b) ? seen.get(e.b) : 0, n = count.get(e.b);
            seen.put(e.b, k + 1);
            double off = (k - (n - 1) / 2.0) * 3;
            double y1 = e.a.y + BOX_H / 2.0, y2 = Math.max(access.y + 14, Math.min(access.y + access.h - 14, e.b.y + BOX_H / 2.0)) + off;
            accessEdges.add(path(tone(e.dotted ? "d" : "", e.a), e.a.id, e.b.id, access.x + access.w, y2, e.b.x - 2, e.b.y + BOX_H / 2.0 + off));
        }
    }

    /** The classes of a line that belongs to a target: its colour added, with its own arrow. */
    private String tone(String cls, Box target) {
        Integer h = hue.get(target);
        return h == null ? cls : (cls + " t" + h).trim();
    }

    private static String path(String cls, String a, String b, double x1, double y1, double x2, double y2) {
        double mx = (x1 + x2) / 2;
        java.util.regex.Matcher t = java.util.regex.Pattern.compile("\\bt(\\d+)").matcher(cls);
        String arrow = t.find() ? "map-t" + t.group(1) : "map-arrow";
        return String.format(Locale.ROOT,
            "<path%s data-a=\"%s\" data-b=\"%s\" d=\"M%.1f %.1fC%.1f %.1f %.1f %.1f %.1f %.1f\" marker-end=\"url(#%s)\"/>\n",
            cls.isEmpty() ? "" : " class=\"" + cls + "\"", a, b, x1, y1, mx, y1, mx, y2, x2, y2, arrow);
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

    private double width;

    private void layout() {
        int rows = 0;
        for (List<Box> c : cols) rows = Math.max(rows, c.size());
        double x = PAD, top0 = TOP + (paced.isEmpty() ? 0 : AQ_BAND);
        for (List<Box> col : cols) {
            double w = 0;
            for (Box b : col) w = Math.max(w, Math.max(b.label.length() * 7.4, b.note.length() * (b.path ? 6.7 : 6.1)) + 26);
            w = Math.ceil(w);
            double block = col.size() * BOX_H + (col.size() - 1) * GAP;
            double top = top0 + (rows * BOX_H + (rows - 1) * GAP - block) / 2;
            for (int i = 0; i < col.size(); i++) {
                Box b = col.get(i);
                b.x = x;
                b.y = top + i * (BOX_H + GAP);
                b.w = w;
            }
            x += w + COL_GAP;
        }
        width = x - COL_GAP + PAD;
        bottom = top0 + rows * BOX_H + (rows - 1) * GAP;
        if (!controllers.isEmpty()) bottom += 44 + controllers.size() * (BOX_H + GAP) - GAP;
    }

    // ---- Drawing ----

    private double bottom;

    private Box col(int kind) {
        for (List<Box> c : cols) if (!c.isEmpty() && c.get(0).col == kind) return c.get(0);
        return null;
    }

    private Box box(String id) {
        for (List<Box> c : cols) for (Box b : c) if (b.id.equals(id)) return b;
        return null;
    }

    private static String line(String cls, String marker, String d) {
        return "<path class=\"" + cls + "\" d=\"" + d + "\"" + (marker == null ? "" : " marker-end=\"url(#" + marker + ")\"") + "/>\n";
    }

    private static String f(String fmt, Object... a) { return String.format(Locale.ROOT, fmt, a); }

    /** A box of its own: Access, Control, auto quality, the controllers. */
    private static String card(String cls, String k, double x, double y, double w, double h, String label, String note) {
        return card(cls, k, x, y, w, h, label, note, false);
    }

    /** {@code mono}: the second line is a format's paths. */
    private static String card(String cls, String k, double x, double y, double w, double h, String label, String note, boolean mono) {
        double cx = x + w / 2, cy = y + h / 2;
        return f("<g class=\"%s\" data-k=\"%s\"><rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" rx=\"9\"/>", cls, k, x, y, w, h)
            + (note.isEmpty()
                ? f("<text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\">%s</text>", cx, cy + 4.5, esc(label))
                : f("<text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\">%s</text><text class=\"%s\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\">%s</text>",
                    cx, cy - 4, esc(label), mono ? "s p" : "s", cx, cy + 12, esc(note)))
            + "</g>\n";
    }

    /** The SVG: themed for light and dark, with data-a/data-b on edges for the site's hovering. */
    public String svg(String title) {
        int dx = controllers.isEmpty() ? 0 : LANE + 10, dy = app.isEmpty() ? 0 : APP_TOP;
        double w = width + dx, frameBottom = dy + bottom + 18, legendY = (app.isEmpty() ? bottom + dy : frameBottom) + 28;
        StringBuilder s = new StringBuilder();
        s.append(f("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 %d %d\" role=\"img\" aria-labelledby=\"map-title\" class=\"module-map\">\n",
            Math.round(w), Math.round(legendY + 18)));
        s.append("<title id=\"map-title\">").append(esc(title)).append("</title>\n");
        s.append("<style>\n")
            .append(".module-map{--ink:#082f4a;--soft:#2b546d;--line:#6d8797;--mod:#0c6aba;--card:#ffffff;--ctl:#b8420b;--aq:#7a3fb0;")
            .append("font-family:system-ui,-apple-system,'Segoe UI',Roboto,sans-serif}\n")
            .append("@media (prefers-color-scheme:dark){.module-map{--ink:#e6f1f6;--soft:#a9c3d3;--line:#7f9aab;--mod:#5aa9e6;--card:#0d2a40;--ctl:#f59a5c;--aq:#c79bf2}}\n")
            .append(".module-map text{fill:var(--ink);font-size:13px}\n")
            .append(".module-map .h{font-weight:700;font-size:14px}\n")
            .append(".module-map .s{font-size:11px;fill:var(--soft)}\n")
            .append(".module-map .p{font-family:ui-monospace,Menlo,Consolas,monospace}\n")
            .append(".module-map rect{fill:var(--card);stroke:var(--soft);stroke-opacity:.6;stroke-width:1.3;stroke-dasharray:5 4}\n")
            .append(".module-map .m rect{stroke:var(--mod);stroke-opacity:1;stroke-width:1.8;stroke-dasharray:none}\n")
            .append(".module-map .u rect{stroke-dasharray:none;stroke-opacity:.35;fill-opacity:0}\n")
            .append(".module-map path{fill:none;stroke:var(--line);stroke-opacity:.75;stroke-width:1.2}\n")
            .append(".module-map path.d{stroke-dasharray:2 4}\n")
            .append(".module-map .a{fill:var(--line)}\n");
        if (!controllers.isEmpty()) s.append(".module-map .c rect{stroke:var(--ctl);stroke-opacity:1}\n")
            .append(".module-map .m.c rect{stroke-width:1.8}\n")
            .append(".module-map path.c{stroke:var(--ctl);stroke-opacity:1;stroke-width:1.5}\n")
            .append(".module-map .ca{fill:var(--ctl)}\n")
            .append(".module-map text.ct{fill:var(--ctl);font-weight:700;font-size:14px}\n");
        if (!paced.isEmpty()) s.append(".module-map .q rect{stroke:var(--aq);stroke-opacity:1}\n")
            .append(".module-map path.q{stroke:var(--aq);stroke-opacity:1;stroke-dasharray:6 4;stroke-width:1.5}\n")
            .append(".module-map .qa{fill:var(--aq)}\n")
            .append(".module-map text.qt{fill:var(--aq)}\n");
        if (!app.isEmpty()) s.append(".module-map .app rect{fill:none;stroke:var(--mod);stroke-width:1.5;stroke-dasharray:none;stroke-opacity:1}\n")
            .append(".module-map .app rect.pill{fill:var(--card)}\n");
        StringBuilder light = new StringBuilder(), dark = new StringBuilder();
        java.util.Set<Integer> used = new java.util.TreeSet<>(hue.values());
        for (int h : used) {
            light.append("--t").append(h).append(":").append(HUES[h][0]).append(";");
            dark.append("--t").append(h).append(":").append(HUES[h][1]).append(";");
            s.append(".module-map path.t").append(h).append("{stroke:var(--t").append(h).append(");stroke-opacity:.9;stroke-width:1.4}")
                .append(".module-map .ta").append(h).append("{fill:var(--t").append(h).append(")}\n");
        }
        if (!used.isEmpty()) s.append(".module-map{").append(light).append("}\n")
            .append("@media (prefers-color-scheme:dark){.module-map{").append(dark).append("}}\n");
        s.append("</style>\n");
        s.append("<defs>").append(marker("map-arrow", "a"));
        for (int h : used) s.append(marker("map-t" + h, "ta" + h));
        if (!controllers.isEmpty()) s.append(marker("map-ctl", "ca"));
        if (!paced.isEmpty()) s.append(marker("map-aq", "qa"));
        s.append("</defs>\n");
        if (!app.isEmpty()) {
            String text = String.join(", ", app);
            double pw = 60 + text.length() * 6.6;
            s.append(f("<g class=\"app\"><rect x=\"6\" y=\"12\" width=\"%.1f\" height=\"%.1f\" rx=\"16\"/>", w - 12, frameBottom - 12))
                .append(f("<rect class=\"pill\" x=\"%.1f\" y=\"0\" width=\"%.1f\" height=\"24\" rx=\"12\"/>", w / 2 - pw / 2, pw))
                .append(f("<text x=\"%.1f\" y=\"16.5\" text-anchor=\"middle\"><tspan style=\"font-weight:700\">App</tspan>  ·  %s</text></g>\n", w / 2, esc(text)));
        }
        if (dx != 0 || dy != 0) s.append(f("<g transform=\"translate(%d %d)\">\n", dx, dy));
        for (List<Box> col : cols) {
            Box b = col.get(0);
            // Just over its own first box, so a short column's name isn't left high above it;
            // left of an auto quality arrow that lands on that box
            double arrow = paced.isEmpty() ? Double.NaN : aqArrowInto(b), half = COLUMNS[b.col].length() * 4.6;
            if (!Double.isNaN(arrow) && b.x + b.w / 2 + half > arrow - 8) {
                s.append(f("<text class=\"h\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"end\">%s</text>\n", arrow - 8, b.y - 12, COLUMNS[b.col]));
            } else {
                s.append(f("<text class=\"h\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\">%s</text>\n", b.x + b.w / 2, b.y - 12, COLUMNS[b.col]));
            }
        }
        for (Edge e : edges) {
            String cls = e.dotted ? "d" : "";
            if (e.b.col == USES) cls = tone(cls, e.a);
            s.append(path(cls, e.a.id, e.b.id, e.a.x + e.a.w, e.a.y + BOX_H / 2.0, e.b.x - 2, e.b.y + BOX_H / 2.0));
        }
        for (String a : accessEdges) s.append(a);
        if (!paced.isEmpty()) autoQuality(s);
        if (!controllers.isEmpty()) controlLane(s);
        for (List<Box> col : cols) {
            for (Box b : col) {
                String cls = b.col == USES ? "u" : b.module ? "m" : "";
                String c = card(("n " + cls).trim(), b.id, b.x, b.y, b.w, b.h, b.label, b.note, b.path);
                s.append(b.has.isEmpty() ? c : c.replaceFirst(" data-k=\"([^\"]*)\"", " data-k=\"$1\" data-has=\"" + esc(b.has) + "\""));
            }
        }
        if (dx != 0 || dy != 0) s.append("</g>\n");
        // Legend
        double ly = legendY;
        s.append(f("<g class=\"n m\"><rect x=\"%d\" y=\"%.1f\" width=\"26\" height=\"14\" rx=\"4\"/></g><text class=\"s\" x=\"%d\" y=\"%.1f\">a module</text>\n",
            PAD, ly - 11, PAD + 34, ly));
        // The others only when something is still in the app, has no test, or the lanes are there
        int lx = PAD + 120;
        boolean inApp = false, untested = false;
        for (List<Box> col : cols) for (Box b : col) if (b.col != USES && !b.module) inApp = true;
        for (Edge e : edges) if (e.dotted) untested = true;
        for (String a : accessEdges) if (a.startsWith("<path class=\"d\"") || a.startsWith("<path class=\"d ")) untested = true;
        if (inApp) {
            s.append(f("<g class=\"n\"><rect x=\"%d\" y=\"%.1f\" width=\"26\" height=\"14\" rx=\"4\"/></g><text class=\"s\" x=\"%d\" y=\"%.1f\">still inside the app</text>\n",
                lx, ly - 11, lx + 34, ly));
            lx += 170;
        }
        if (untested) {
            s.append(f("<path class=\"d\" d=\"M%d %.1fH%d\"/><text class=\"s\" x=\"%d\" y=\"%.1f\">no automated test plays it yet</text>\n",
                lx, ly - 4, lx + 26, lx + 34, ly));
            lx += 240;
        }
        if (!controllers.isEmpty()) {
            s.append(f("<path class=\"c\" d=\"M%d %.1fH%d\"/><text class=\"s\" x=\"%d\" y=\"%.1f\">control, back to the phone</text>\n",
                lx, ly - 4, lx + 26, lx + 34, ly));
            lx += 220;
        }
        if (!paced.isEmpty()) {
            s.append(f("<path class=\"q\" d=\"M%d %.1fH%d\"/><text class=\"s\" x=\"%d\" y=\"%.1f\">auto quality, back to the capture and encoder</text>\n",
                lx, ly - 4, lx + 26, lx + 34, ly));
        }
        s.append("</svg>\n");
        return s.toString();
    }

    private static String marker(String id, String cls) {
        return "<marker id=\"" + id + "\" viewBox=\"0 0 10 10\" refX=\"9\" refY=\"5\" markerWidth=\"6\" markerHeight=\"6\" orient=\"auto\">"
            + "<path class=\"" + cls + "\" d=\"M0 0L10 5L0 10z\" style=\"stroke:none\"/></marker>";
    }

    /**
     * Auto quality, in core, over the gap between the codecs and the formats: the formats that
     * report their viewers' pace climb into it; out of it, to every codec and source that declares
     * what it takes ({@link Module#tuned}), with those words: the codecs below it, the sources back
     * along the top (the first on its top, the others on their right).
     */
    /** Where an auto quality arrow lands on the top of {@code b}, or NaN if none does. */
    private double aqArrowInto(Box b) {
        List<Box> codecs = tuned(2), sources = tuned(0);
        if (!codecs.isEmpty() && b == codecs.get(0)) return b.x + b.w - 10;
        if (!sources.isEmpty() && b == sources.get(0)) return b.x + b.w - 14;
        return Double.NaN;
    }

    /** The boxes of column {@code col} that auto quality changes, as their modules declare it. */
    private List<Box> tuned(int col) {
        List<Box> out = new ArrayList<>();
        for (List<Box> c : cols) for (Box x : c) if (x.col == col && byId.get(x.id).tuned != 0) out.add(x);
        return out;
    }

    private void autoQuality(StringBuilder s) {
        List<Box> codecs = tuned(2), sources = tuned(0);
        Box codec = codecs.isEmpty() ? null : codecs.get(0);
        double bw = 167, bh = BOX_H;
        // Over the gap between the codecs and the formats: it reads the formats and sets the codecs
        Box first = paced.get(0);
        double gapLeft = codec != null ? codec.x + codec.w : first.x - COL_GAP;
        double x = (gapLeft + first.x) / 2 - bw / 2, y = TOP + 6, yb = y + bh;
        // In from below: each format that reports its viewers' pace climbs beside the formats
        for (int i = 0; i < paced.size(); i++) {
            Box f = paced.get(i);
            double lane = f.x - 10 - i * 8;
            s.append(line("q", "map-aq", f("M%.1f %.1fQ%.1f %.1f %.1f %.1fL%.1f %.1f",
                f.x + 8, f.y, lane, f.y, lane, f.y - 14, lane, yb + 2)));
        }
        // Out to the codecs that take it: down into the first, beside the column into the others
        for (int i = 0; i < codecs.size(); i++) {
            Box c = codecs.get(i);
            if (i == 0) {
                double ex = c.x + c.w - 10;
                s.append(line("q", "map-aq", f("M%.1f %.1fL%.1f %.1f", ex, yb, ex, c.y - 2)));
                s.append(f("<text class=\"s qt\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"end\">%s</text>\n", ex - 6, (yb + c.y) / 2,
                    esc(Tuned.words(byId.get(c.id).tuned))));
            } else {
                double lane = c.x + c.w + 18 + (i - 1) * 6, ty = c.y + 12;
                s.append(line("q", "map-aq", f("M%.1f %.1fL%.1f %.1fQ%.1f %.1f %.1f %.1fL%.1f %.1f",
                    lane, yb, lane, ty - 8, lane, ty, lane - 8, ty, c.x + c.w + 2, ty)));
            }
        }
        // Out to the sources that take it: along the top, then down to the first one's top and
        // beside the sources to the others' right, each with what it takes
        for (int i = 0; i < sources.size(); i++) {
            Box src = sources.get(i);
            double sy = y + 12 + i * 10, mid;
            String words = esc(Tuned.words(byId.get(src.id).tuned));
            if (i == 0) {
                double ex = src.x + src.w - 14;
                s.append(line("q", "map-aq", f("M%.1f %.1fL%.1f %.1fQ%.1f %.1f %.1f %.1fL%.1f %.1f",
                    x, sy, ex + 14, sy, ex, sy, ex, sy + 14, ex, src.y - 2)));
                mid = (sy + src.y) / 2;
                s.append(f("<text class=\"s qt\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"end\">%s</text>\n", ex - 6, mid, words));
            } else {
                double ex = src.x + src.w + 2, ty = src.y + BOX_H / 2.0, lane = src.x + src.w + 26 + (i - 1) * 8;
                s.append(line("q", "map-aq", f("M%.1f %.1fL%.1f %.1fQ%.1f %.1f %.1f %.1fL%.1f %.1fQ%.1f %.1f %.1f %.1fL%.1f %.1f",
                    x, sy, lane + 14, sy, lane, sy, lane, sy + 14, lane, ty - 14, lane, ty, lane - 14, ty, ex, ty)));
                mid = (sy + ty) / 2;
                s.append(f("<text class=\"s qt\" x=\"%.1f\" y=\"%.1f\">%s</text>\n", lane + 6, mid, words));
            }
        }
        s.append(card("n q", "auto-quality", x, y, bw, bh, "Auto quality", "in core"));
    }

    /**
     * The control lane, under the map: the targets that control lead into Control (in core, a
     * switch per source), one line from it splits to the controllers, and each curves back into
     * the source it acts on.
     */
    private void controlLane(StringBuilder s) {
        Box fmt = col(3), first = col(0);
        double top = bottom - controllers.size() * (BOX_H + GAP) + GAP;
        s.append(f("<text class=\"ct\" x=\"%.1f\" y=\"%.1f\">Control</text><text class=\"s\" x=\"%.1f\" y=\"%.1f\">from viewers and NVRs, back to the phone</text>\n",
            first.x, top - 20, first.x + 60, top - 20));
        double cw = 0;
        for (Part p : controllers) cw = Math.max(cw, Math.max(p.label.length() * 7.4, p.note.length() * 6.1) + 26);
        cw = Math.ceil(cw);
        // As wide as its words, clear of the targets the lines come from
        double kw = Math.max(fmt != null ? fmt.w : 0, 167), kx = fmt != null ? fmt.x : first.x + cw + 200;
        for (Box t : controlling) kx = Math.min(kx, t.x - 50 - kw);
        double ky = top + (controllers.size() * (BOX_H + GAP) - GAP) / 2 - BOX_H / 2.0, kc = ky + BOX_H / 2.0;
        for (int i = 0; i < controlling.size(); i++) {
            Box t = controlling.get(i);
            double ty = t.y + BOX_H / 2.0 + 8, ey = kc - 8 + i * 6;
            s.append(line("c", "map-ctl", f("M%.1f %.1fC%.1f %.1f %.1f %.1f %.1f %.1f", t.x - 2, ty, t.x - 60, ty, kx + kw + 60, ey, kx + kw + 2, ey)));
        }
        double split = (first.x + cw + kx) / 2;
        s.append(line("c", null, f("M%.1f %.1fH%.1f", kx, kc, split)));
        for (int i = 0; i < controllers.size(); i++) {
            Part p = controllers.get(i);
            double y = top + i * (BOX_H + GAP), cy = y + BOX_H / 2.0;
            s.append(line("c", "map-ctl", f("M%.1f %.1fC%.1f %.1f %.1f %.1f %.1f %.1f", split, kc, split - 60, kc, first.x + cw + 70, cy, first.x + cw + 2, cy)));
            Box src = box(p.drives);
            double sy = src.y + BOX_H / 2.0, lane = first.x - 14 - i * 12;
            s.append(line("c", "map-ctl", f("M%.1f %.1fC%.1f %.1f %.1f %.1f %.1f %.1f", first.x, cy, lane, cy, lane, sy, first.x - 2, sy)));
            s.append(card(p.module ? "n m c" : "n c", p.id, first.x, y, cw, BOX_H, p.label, p.note));
        }
        s.append(card("n c", "control-switch", kx, ky, kw, BOX_H, "Control", "in core, a switch per source"));
    }

    private static String esc(String t) {
        return t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String slug(String t) {
        return t.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }
}
